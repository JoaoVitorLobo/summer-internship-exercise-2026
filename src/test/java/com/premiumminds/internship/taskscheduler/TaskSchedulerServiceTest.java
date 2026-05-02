package com.premiumminds.internship.taskscheduler;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class TaskSchedulerServiceTest {

    private TaskSchedulerService service;

    @BeforeEach
    void setUp() {
        service = new TaskSchedulerService();
    }

    @Test
    void testSingleTaskNoDependencies() {

        Task a = new Task("A", 1, Set.of());
        List<Task> order = service.getExecutionOrder(Set.of(a));

        assertEquals(1, order.size());
        assertEquals("A", order.get(0).getId());
    }

    @Test
    void testLinearDependency() {
        Task a = new Task("A", 1, Set.of());
        Task b = new Task("B", 1, Set.of("A"));

        List<Task> order = service.getExecutionOrder(Set.of(b, a));

        assertEquals(2, order.size());
        assertEquals("A", order.get(0).getId());
        assertEquals("B", order.get(1).getId());
    }

    @Test
    void testPriorityBreaksTie() {
        Task a = new Task("A", 1, Set.of());
        Task b = new Task("B", 2, Set.of("A"));
        Task c = new Task("C", 1, Set.of("A"));

        List<Task> order = service.getExecutionOrder(Set.of(a, b, c));

        assertEquals(3, order.size());
        assertEquals("A", order.get(0).getId());
        assertEquals("C", order.get(1).getId());
        assertEquals("B", order.get(2).getId());
    }

    @Test
    void testCircularDependencyThrows() {
        Task a = new Task("A", 1, Set.of("B"));
        Task b = new Task("B", 1, Set.of("A"));

        assertThrows(IllegalArgumentException.class,
                () -> service.getExecutionOrder(Set.of(a, b)));
    }

    @Test
    void testMissingDependencyThrows() {
        Task a = new Task("A", 1, Set.of("X"));

        assertThrows(IllegalArgumentException.class,
                () -> service.getExecutionOrder(Set.of(a)));
    }

    @Test
    void testEligibleTasksNoDependencies() {
        Task a = new Task("A", 1, Set.of());
        Task b = new Task("B", 1, Set.of());

        List<Task> eligible = service.getEligibleTasks(Set.of(a, b));

        assertEquals(2, eligible.size());
    }

    @Test
    void testEligibleTasksWithPendingDependency() {
        Task a = new Task("A", 1, Set.of());
        Task b = new Task("B", 1, Set.of("A"));

        List<Task> eligible = service.getEligibleTasks(Set.of(a, b));

        assertEquals(1, eligible.size());
        assertEquals("A", eligible.get(0).getId());
    }

    // Verifies the full stateful flow: incremental addTask, bulk transitions, and rebuilding the order.
    @Test
    void testIncrementalFlowWithBulkTransitions() {
        Task a = new Task("A", 2, Set.of());
        Task b = new Task("B", 2, Set.of("A"));
        Task c = new Task("C", 1, Set.of("A"));
        Task d = new Task("D", 3, Set.of("B", "C"));

        service.addTask(List.of(a, b, c));
        service.addTask(d);

        assertEquals(List.of("A", "C", "B", "D"), taskIds(service.getExecutionOrder()));
        assertEquals(List.of("A"), taskIds(service.getEligibleTasks()));

        service.moveTasksToInProgress();

        assertEquals(TaskStatus.IN_PROGRESS, a.getStatus());
        assertEquals(TaskStatus.IN_PROGRESS, b.getStatus());
        assertEquals(TaskStatus.IN_PROGRESS, c.getStatus());
        assertEquals(TaskStatus.IN_PROGRESS, d.getStatus());
        assertTrue(service.getEligibleTasks().isEmpty());

        service.moveTasksToCompleted();

        assertEquals(TaskStatus.COMPLETED, a.getStatus());
        assertEquals(TaskStatus.COMPLETED, b.getStatus());
        assertEquals(TaskStatus.COMPLETED, c.getStatus());
        assertEquals(TaskStatus.COMPLETED, d.getStatus());

        Task e = new Task("E", 4, Set.of());
        Task f = new Task("F", 5, Set.of("E"));

        service.addTask(List.of(e, f));

        assertEquals(List.of("A", "C", "B", "D", "E", "F"), taskIds(service.getExecutionOrder()));
        assertEquals(List.of("E"), taskIds(service.getEligibleTasks()));
    }

    // Verifies that adding an empty batch does not change the current state.
    @Test
    void testAddEmptyTaskCollectionDoesNothing() {
        service.addTask(List.of());

        assertTrue(service.getExecutionOrder().isEmpty());
        assertTrue(service.getEligibleTasks().isEmpty());
    }

    // Verifies that multiple single-task additions accumulate into one coherent order.
    @Test
    void testAddTaskInMultipleBatchesKeepsAccumulativeOrder() {
        Task a = new Task("A", 1, Set.of());
        Task b = new Task("B", 2, Set.of("A"));
        Task c = new Task("C", 3, Set.of("B"));

        service.addTask(a);
        service.addTask(b);
        service.addTask(c);

        assertEquals(List.of("A", "B", "C"), taskIds(service.getExecutionOrder()));
    }

    // Verifies that no task becomes eligible once everything has already been completed.
    @Test
    void testEligibleTasksEmptyAfterAllTasksCompleted() {
        Task a = new Task("A", 1, Set.of());
        Task b = new Task("B", 1, Set.of("A"));

        service.addTask(List.of(a, b));
        service.moveTasksToInProgress();
        service.moveTasksToCompleted();

        assertTrue(service.getEligibleTasks().isEmpty());
    }

    // Verifies that moving tasks to IN_PROGRESS does nothing when no task is pending anymore.
    @Test
    void testMoveTasksToInProgressOnCompletedTasksDoesNothing() {
        Task a = new Task("A", 1, Set.of());
        Task b = new Task("B", 1, Set.of());

        service.addTask(List.of(a, b));
        service.moveTasksToInProgress();
        service.moveTasksToCompleted();

        service.moveTasksToInProgress();

        assertEquals(TaskStatus.COMPLETED, a.getStatus());
        assertEquals(TaskStatus.COMPLETED, b.getStatus());
    }

    // Verifies that moving tasks directly to COMPLETED does nothing while they are still pending.
    @Test
    void testMoveTasksToCompletedOnPendingTasksDoesNothing() {
        Task a = new Task("A", 1, Set.of());
        Task b = new Task("B", 1, Set.of());

        service.addTask(List.of(a, b));
        service.moveTasksToCompleted();

        assertEquals(TaskStatus.PENDING, a.getStatus());
        assertEquals(TaskStatus.PENDING, b.getStatus());
    }

    // Verifies that empty inputs return empty results on both query methods.
    @Test
    void testEmptyCollectionsReturnEmptyResults() {
        assertTrue(service.getExecutionOrder(List.of()).isEmpty());
        assertTrue(service.getEligibleTasks(List.of()).isEmpty());
    }

    // Verifies that a task with a missing dependency is rejected when added.
    @Test
    void testAddTaskMissingDependencyThrows() {
        Task a = new Task("A", 1, Set.of("X"));

        assertThrows(IllegalArgumentException.class,
                () -> service.addTask(a));
    }

    // Verifies that a cycle formed by the added batch is rejected.
    @Test
    void testAddTaskCircularDependencyThrows() {
        Task a = new Task("A", 1, Set.of("B"));
        Task b = new Task("B", 1, Set.of("A"));

        assertThrows(IllegalArgumentException.class,
                () -> service.addTask(List.of(a, b)));
    }

    // Verifies that two tasks with the same id cannot be added together.
    @Test
    void testAddTaskDuplicateIdThrows() {
        Task a1 = new Task("A", 1, Set.of());
        Task a2 = new Task("A", 2, Set.of());

        assertThrows(IllegalArgumentException.class,
                () -> service.addTask(List.of(a1, a2)));
    }

    // Verifies that eligible tasks are returned in priority order when all are ready.
    @Test
    void testEligibleTasksAreOrderedByPriority() {
        Task a = new Task("A", 3, Set.of());
        Task b = new Task("B", 1, Set.of());
        Task c = new Task("C", 2, Set.of());

        service.addTask(List.of(a, b, c));

        assertEquals(List.of("B", "C", "A"), taskIds(service.getEligibleTasks()));
    }

    // Verifies that once a dependency is completed, its dependent tasks become eligible.
    @Test
    void testEligibleTasksAfterDependencyIsCompleted() {
        Task a = new Task("A", 1, Set.of());
        Task b = new Task("B", 2, Set.of("A"));
        Task c = new Task("C", 1, Set.of("A"));

        service.addTask(List.of(a, b, c));

        a.setStatus(TaskStatus.COMPLETED);

        assertEquals(List.of("C", "B"), taskIds(service.getEligibleTasks()));
    }

    // Verifies that the legacy overloads still apply the bulk transition to every matching task.
    @Test
    void testLegacyBulkTransitionOverloadsApplyToMatchingTasks() {
        Task a = new Task("A", 1, Set.of());
        Task b = new Task("B", 2, Set.of());

        service.addTask(List.of(a, b));

        service.moveTasksToInProgress(Set.of("ignored-1", "ignored-2"));

        assertEquals(TaskStatus.IN_PROGRESS, a.getStatus());
        assertEquals(TaskStatus.IN_PROGRESS, b.getStatus());

        service.moveTasksToCompleted(Set.of("still-ignored"));

        assertEquals(TaskStatus.COMPLETED, a.getStatus());
        assertEquals(TaskStatus.COMPLETED, b.getStatus());
    }

    private List<String> taskIds(List<Task> tasks) {
        List<String> ids = new ArrayList<>();

        for (Task task : tasks) {
            ids.add(task.getId());
        }

        return ids;
    }
}
