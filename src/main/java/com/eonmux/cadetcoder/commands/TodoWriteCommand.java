package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.session.TodoItem;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.*;

import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Adds, updates, removes and clears the to-dos of the session.
 *
 * <p>Every change reads the list, builds a new one and stores it while holding the lock of the
 * run's {@link SessionStore}, so two changes made at once cannot lose each other.</p>
 */
@Command (name = "todowrite", description = "Create and manage a structured task list")
public final class TodoWriteCommand implements CommandRegistry.Command, Callable<Integer> {

    /** Longest task text accepted. */
    private static final int MAX_CONTENT_LENGTH = 1000;

    /** The run's session, which holds the list. */
    private final Supplier<SessionStore> sessions;

    @Parameters (index = "0", description = "Action: add, update, remove, clear")
    private String action;

    @Parameters (index = "1..*", description = "Task content or ID (for update/remove)")
    private String[] taskParts;

    @Option (names = {"-s", "--status"}, description = "Status: pending, in_progress, completed")
    private String status = null;

    @Option (names = {"-p", "--priority"}, description = "Priority: high, medium, low")
    private String priority = "medium";

    @Option (names = {"-i", "--id"}, description = "Task ID for update operations")
    private String taskId;

    /** @param sessions the run's session, opened when the list is first changed */
    public TodoWriteCommand(Supplier<SessionStore> sessions) {
        this.sessions = Objects.requireNonNull(sessions, "sessions");
    }

    @Override
    public Integer call() throws Exception {
        List<String> args = new ArrayList<>();
        if (action != null) {
            args.add(action);
        }
        if (taskParts != null) {
            Collections.addAll(args, taskParts);
        }
        if (status != null) {
            args.add("--status");
            args.add(status);
        }
        if (priority != null && !priority.equals("medium")) {
            args.add("--priority");
            args.add(priority);
        }
        if (taskId != null) {
            args.add("--id");
            args.add(taskId);
        }
        return execute(args.toArray(new String[0]));
    }

    @Override
    public int execute(String[] args) {
        if (args.length == 0) {
            OutputFormatter.printError("No action provided. Use: add, update, remove, or clear");
            return 1;
        }

        TodoArguments    parsed  = TodoArguments.parse(args);
        Optional<String> unknown = parsed.unknownOption();
        if (unknown.isPresent()) {
            OutputFormatter.printError("Unknown option: " + unknown.get());
            OutputFormatter.printInfo("Usage: " + CommandUsage.render(getUsage()));
            return 1;
        }

        return switch (parsed.action()) {
            case ADD -> addTodo(parsed.content(),
                                parsed.status() != null ? parsed.status() : "pending",
                                parsed.priority());
            case UPDATE -> updateTodo(parsed.target(), parsed.status());
            case REMOVE -> removeTodo(parsed.target());
            case CLEAR -> clearTodos();
        };
    }

    private int addTodo(String content, String statusStr, String priorityStr) {
        if (reportIfUnusableContent(content)) {
            return 1;
        }
        Optional<TodoItem> todo = newTodoOrReport(content, statusStr, priorityStr);
        if (todo.isEmpty()) {
            return 1;
        }

        SessionStore session = sessions.get();
        synchronized (session) {
            List<TodoItem> todos = new ArrayList<>(session.getTodoList());
            todos.add(todo.get());
            storeAndSave(session, todos);
        }

        OutputFormatter.printSuccess("Added todo [" + todo.get().getId() + "]: " + content);
        return 0;
    }

    /** @return whether the task text was rejected, after saying why */
    private static boolean reportIfUnusableContent(String content) {
        if (content.isEmpty()) {
            OutputFormatter.printError("Todo content cannot be empty");
            return true;
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            OutputFormatter.printError("Todo content exceeds maximum length (1000 characters)");
            return true;
        }
        return false;
    }

    /** @return a new to-do, or empty when the status or priority names none, after saying so */
    private static Optional<TodoItem> newTodoOrReport(String content, String statusStr,
                                                      String priorityStr) {
        try {
            return Optional.of(new TodoItem(generateId(), content, TodoItem.Status.named(statusStr),
                                            TodoItem.Priority.valueOf(priorityStr.toUpperCase())));
        } catch (IllegalArgumentException e) {
            OutputFormatter.printError("Invalid status or priority value. "
                    + "Valid status: pending, in_progress, completed. "
                    + "Valid priority: high, medium, low");
            return Optional.empty();
        }
    }

    private int updateTodo(String idOrContent, String statusStr) {
        Optional<TodoItem.Status> newStatus = statusNamedOrReport(statusStr);
        if (newStatus.isEmpty()) {
            return 1;
        }

        SessionStore session = sessions.get();
        synchronized (session) {
            List<TodoItem>     todos  = session.getTodoList();
            Optional<TodoItem> target = findTargetOrReport(todos, idOrContent);
            if (target.isEmpty()) {
                return 1;
            }
            storeAndSave(session, withStatusOf(todos, target.get().getId(), newStatus.get()));
            OutputFormatter.printSuccess("Updated todo [" + target.get().getId() + "] to "
                                         + newStatus.get());
            return 0;
        }
    }

    /** @return the status an update names, or empty when it names none, after saying so */
    private static Optional<TodoItem.Status> statusNamedOrReport(String statusStr) {
        if (statusStr == null) {
            OutputFormatter.printError("update requires -s <status> "
                    + "(pending, in_progress, completed)");
            return Optional.empty();
        }
        try {
            return Optional.of(TodoItem.Status.named(statusStr));
        } catch (IllegalArgumentException e) {
            OutputFormatter.printError("Invalid status value: " + statusStr
                    + ". Valid status: pending, in_progress, completed");
            return Optional.empty();
        }
    }

    /**
     * A new list in which the to-do with the given id carries the new status.
     *
     * <p>Every other to-do is the same instance as before. {@link TodoItem} is immutable, so the
     * status change is a rebuilt item, and the session's state changes only when the new list is
     * stored.</p>
     */
    private static List<TodoItem> withStatusOf(List<TodoItem> todos, String id,
                                               TodoItem.Status newStatus) {
        return todos.stream()
                    .map(todo -> todo.getId().equals(id) ? todo.withStatus(newStatus) : todo)
                    .collect(Collectors.toCollection(ArrayList::new));
    }

    private int removeTodo(String idOrContent) {
        SessionStore session = sessions.get();
        synchronized (session) {
            List<TodoItem>     todos  = session.getTodoList();
            Optional<TodoItem> target = findTargetOrReport(todos, idOrContent);
            if (target.isEmpty()) {
                return 1;
            }
            String removeId = target.get().getId();
            storeAndSave(session, todos.stream()
                                       .filter(todo -> !todo.getId().equals(removeId))
                                       .collect(Collectors.toCollection(ArrayList::new)));
            OutputFormatter.printSuccess("Removed todo [" + removeId + "]: " + target.get().getContent());
            return 0;
        }
    }

    private int clearTodos() {
        SessionStore session = sessions.get();
        synchronized (session) {
            storeAndSave(session, new ArrayList<>());
            OutputFormatter.printSuccess("Cleared all todos");
            return 0;
        }
    }

    private static void storeAndSave(SessionStore session, List<TodoItem> todos) {
        session.setTodoList(todos);
        session.saveSession();
    }

    /**
     * Finds the single to-do an id-or-content selector names, and says why when there is none.
     *
     * <p>Matching on content alone could silently act on the wrong to-do when several share the
     * same content. An exact id match is therefore preferred (ids are unique); only when no id
     * matches does content count, and then it must match exactly one to-do.</p>
     *
     * @return the to-do, or empty when none or several match; the reason has been printed
     */
    private static Optional<TodoItem> findTargetOrReport(List<TodoItem> todos, String idOrContent) {
        Optional<TodoItem> byId = todos.stream()
                                       .filter(todo -> todo.getId().equals(idOrContent))
                                       .findFirst();
        if (byId.isPresent()) {
            return byId;
        }
        List<TodoItem> byContent = todos.stream()
                                        .filter(todo -> todo.getContent().equals(idOrContent))
                                        .collect(Collectors.toList());
        if (byContent.size() > 1) {
            OutputFormatter.printError("Ambiguous match: " + byContent.size() + " todos have content \""
                                       + idOrContent + "\". Specify the todo id with -i <id> instead.");
            return Optional.empty();
        }
        if (byContent.isEmpty()) {
            OutputFormatter.printError("Todo not found: " + idOrContent);
            return Optional.empty();
        }
        return Optional.of(byContent.get(0));
    }

    private static String generateId() {
        // The full UUID keeps the chance of two to-dos sharing an id negligible.
        return UUID.randomUUID().toString();
    }


    @Override
    public String getUsage() {
        return "todowrite add <content> [options]\n" +
               "todowrite update <id|content> [options]\n" +
               "todowrite remove <id|content>\n" +
               "todowrite clear\n" +
               "todowrite <content>            (shorthand for add <content>)\n" +
               "  -s, --status <status>   pending, in_progress or completed\n" +
               "  -p, --priority <level>  high, medium or low (default: medium)\n" +
               "  -i, --id <id>           Name the task by id instead of by its text";
    }
}
