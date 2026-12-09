package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.session.TodoItem;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.*;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

public class TodoCommandsTest {

    private final SessionStore session = mock(SessionStore.class);
    private TodoReadCommand   todoReadCommand;
    private TodoWriteCommand  todoWriteCommand;
    private TestOutputCapture outputCapture;

    @Before
    public void setUp() {
        todoReadCommand  = new TodoReadCommand(() -> session);
        todoWriteCommand = new TodoWriteCommand(() -> session);
        outputCapture    = new TestOutputCapture();
        outputCapture.startCapture();
    }

    @After
    public void tearDown() {
        outputCapture.stopCapture();
    }

    @Test
    public void testTodoRead_EmptyList() {
        // Mock SessionStore
        when(session.getTodoList()).thenReturn(new ArrayList<>());

        // Execute command
        int exitCode = todoReadCommand.execute(new String[] {});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getStdout()).contains("No todos in the current session");
    }

    @Test
    public void testTodoRead_WithTodos() {
        // Mock SessionStore with todos
        List<TodoItem> todos = new ArrayList<>();
        todos.add(new TodoItem("1", "Complete feature",
                TodoItem.Status.IN_PROGRESS,
                TodoItem.Priority.HIGH));
        todos.add(new TodoItem("2", "Write tests",
                TodoItem.Status.PENDING,
                TodoItem.Priority.MEDIUM));
        todos.add(new TodoItem("3", "Review code",
                TodoItem.Status.COMPLETED,
                TodoItem.Priority.LOW));

        when(session.getTodoList()).thenReturn(todos);

        // Execute command
        int exitCode = todoReadCommand.execute(new String[] {});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        String output = outputCapture.getStdout();
        assertThat(output).contains("Current Todo List");
        assertThat(output).contains("Complete feature");
        assertThat(output).contains("Write tests");
        assertThat(output).contains("Review code");
        assertThat(output).contains("Summary: 1 completed, 1 in progress, 1 pending");
    }

    @Test
    public void testTodoWrite_AddTodo() {
        // Mock SessionStore
        List<TodoItem> todos = new ArrayList<>();
        when(session.getTodoList()).thenReturn(todos);

        // Execute add command
        int exitCode = todoWriteCommand.execute(new String[] {"add", "New task to complete"});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getStdout()).contains("Added todo");
        assertThat(outputCapture.getStdout()).contains("New task to complete");
        verify(session).setTodoList(argThat(list ->
                        list.size() == 1 &&
                        list.get(0).getContent().equals("New task to complete")
                                               ));
    }

    @Test
    public void testTodoWrite_AddWithPriority() {
        // Mock SessionStore
        when(session.getTodoList()).thenReturn(new ArrayList<>());

        // Execute add command with priority
        int exitCode = todoWriteCommand.execute(new String[] {"add", "Urgent task", "-p", "high"});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        verify(session).setTodoList(argThat(list ->
                        list.size() == 1 &&
                        list.get(0).getPriority() == TodoItem.Priority.HIGH
                                               ));
    }

    @Test
    public void testTodoWrite_UpdateStatus() {
        // Mock SessionStore with existing todo
        List<TodoItem> todos = new ArrayList<>();
        TodoItem todo = new TodoItem("123", "Existing task",
                TodoItem.Status.PENDING,
                TodoItem.Priority.MEDIUM);
        todos.add(todo);
        when(session.getTodoList()).thenReturn(todos);

        // Execute update command
        int exitCode = todoWriteCommand.execute(new String[] {"update", "123", "-s", "completed"});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getStdout()).contains("Updated todo");
        // The fix commits a replacement TodoItem (immutability) rather than mutating the live
        // item: the new status is in the committed list, and the original instance is untouched.
        verify(session).setTodoList(argThat(list ->
                list.size() == 1
                && list.get(0).getId().equals("123")
                && list.get(0).getStatus() == TodoItem.Status.COMPLETED));
        assertThat(todo.getStatus()).isEqualTo(TodoItem.Status.PENDING);
    }

    @Test
    public void testTodoWrite_RemoveTodo() {
        // Mock SessionStore with existing todo
        List<TodoItem> todos = new ArrayList<>();
        todos.add(new TodoItem("456", "Task to remove",
                TodoItem.Status.PENDING,
                TodoItem.Priority.LOW));
        when(session.getTodoList()).thenReturn(todos);

        // Execute remove command
        int exitCode = todoWriteCommand.execute(new String[] {"remove", "456"});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getStdout()).contains("Removed todo");
        verify(session).setTodoList(argThat(List::isEmpty));
    }

    @Test
    public void testTodoWrite_ClearAll() {
        // Mock SessionStore

        // Execute clear command
        int exitCode = todoWriteCommand.execute(new String[] {"clear"});

        // Verify
        assertThat(exitCode).isEqualTo(0);
        assertThat(outputCapture.getStdout()).contains("Cleared all todos");
        verify(session).setTodoList(argThat(List::isEmpty));
    }

    @Test
    public void testTodoWrite_NoAction() {
        // Execute command without action
        int exitCode = todoWriteCommand.execute(new String[] {});

        // Verify
        assertThat(exitCode).isEqualTo(1);
        assertThat(outputCapture.getAllOutput()).contains("No action provided");
    }
}