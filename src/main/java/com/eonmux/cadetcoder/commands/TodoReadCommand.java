package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.session.TodoItem;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.Command;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Prints the session's to-do list, grouped by status, with a count of each.
 */
@Command (name = "todoread", description = "Read the current to-do list for the session")
public final class TodoReadCommand implements CommandRegistry.Command, Callable<Integer> {

    /** The shared glyph set, so these marks degrade with the rest of the console. */
    private static final com.eonmux.cadetcoder.ui.Glyphs GLYPHS =
            com.eonmux.cadetcoder.ui.Glyphs.system();

    /** The run's session, which holds the list. */
    private final Supplier<SessionStore> sessions;

    /** @param sessions the run's session, opened when the list is first read */
    public TodoReadCommand(Supplier<SessionStore> sessions) {
        this.sessions = Objects.requireNonNull(sessions, "sessions");
    }

    @Override
    public Integer call() throws Exception {
        return execute(new String[0]);
    }

    @Override
    public int execute(String[] args) {
        List<TodoItem> todos = sessions.get().getTodoList();

        if (todos.isEmpty()) {
            OutputFormatter.println("No todos in the current session");
            return 0;
        }
        // A session file edited by hand can hold an empty entry where a to-do should be.
        if (todos.stream().anyMatch(Objects::isNull)) {
            OutputFormatter.printError("Todo data corrupted: missing required field");
            return 1;
        }

        OutputFormatter.printHeader("Current Todo List");

        OutputFormatter.printSubheader("In Progress:");
        printTodosByStatus(todos, TodoItem.Status.IN_PROGRESS);

        OutputFormatter.printSubheader("Pending:");
        printTodosByStatus(todos, TodoItem.Status.PENDING);

        OutputFormatter.printSubheader("Completed:");
        printTodosByStatus(todos, TodoItem.Status.COMPLETED);

        printSummary(todos);
        return 0;
    }

    private static void printSummary(List<TodoItem> todos) {
        OutputFormatter.printInfo(String.format("Summary: %d completed, %d in progress, %d pending",
                countWithStatus(todos, TodoItem.Status.COMPLETED),
                countWithStatus(todos, TodoItem.Status.IN_PROGRESS),
                countWithStatus(todos, TodoItem.Status.PENDING)));
    }

    private static long countWithStatus(List<TodoItem> todos, TodoItem.Status status) {
        return todos.stream().filter(t -> t.getStatus() == status).count();
    }

    private void printTodosByStatus(List<TodoItem> todos, TodoItem.Status status) {
        todos.stream()
             .filter(t -> t.getStatus() == status)
             .forEach(todo -> {
                 String priority = todo.getPriority() != null ? todo.getPriority().toString() : "UNKNOWN";
                 String marker   = getStatusMarker(todo.getStatus());
                 OutputFormatter.printf("  %s [%s] %s - %s%n",
                         marker, todo.getId(), priority, todo.getContent());
             });
    }

    /**
     * The mark shown against a to-do, drawn from the shared glyph set.
     *
     * <p>{@code COMPLETED} is not the literal {@code "[OK]"}: that is the ASCII spelling of the
     * console's success marker, and the row is printed with a two-space indent that the classifier
     * strips -- so every completed to-do would be read as a success line and coloured green in the
     * shell. Every state has an ASCII fallback for the same terminal.</p>
     */
    private String getStatusMarker(TodoItem.Status status) {
        boolean unicode = GLYPHS.isUnicode();
        switch (status) {
            case COMPLETED:
                return unicode ? "\u25c9" : "[x]";
            case IN_PROGRESS:
                return unicode ? "\u25d0" : "[~]";
            case PENDING:
                return unicode ? "\u25cb" : "[ ]";
            default:
                return unicode ? "\u25cc" : "[?]";
        }
    }


    @Override
    public String getUsage() {
        return "todoread";
    }
}
