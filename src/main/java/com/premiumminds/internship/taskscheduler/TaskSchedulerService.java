package com.premiumminds.internship.taskscheduler;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

public class TaskSchedulerService implements ITaskSchedulerService {

    private static final Comparator<Task> TASK_ORDER = Comparator
            .comparingInt(Task::getPriority)
            .thenComparing(Task::getId);

    private final Map<String, Task> tasksById = new LinkedHashMap<>();
    private final Map<String, Set<String>> graph = new LinkedHashMap<>();
    private List<Task> topologicalOrder = new ArrayList<>();

    @Override
    public List<Task> getEligibleTasks(Collection<Task> tasks) {
        // If the service is still empty, the caller-provided batch becomes the first state.
        initialize(tasks);

        // Delegate to the cached, stateful version of the query.
        return getEligibleTasks();
    }

    @Override
    public List<Task> getExecutionOrder(Collection<Task> tasks) {
        // If the service is still empty, the caller-provided batch becomes the first state.
        initialize(tasks);

        // Delegate to the cached, stateful version of the query.
        return getExecutionOrder();
    }

    /***
     * Returns the cached topological order currently stored in the service.
     */
    public List<Task> getExecutionOrder() {
        // Return a defensive copy so callers cannot mutate the cached order.
        return new ArrayList<>(topologicalOrder);
    }

    /***
     * Returns the tasks that are ready to run according to the cached order.
     * A task is eligible only when it is still pending and all dependencies are completed.
     */
    public List<Task> getEligibleTasks() {
        // Collect the tasks that can be started right now.
        List<Task> eligibleTasks = new ArrayList<>();

        for (Task task : topologicalOrder) {
            // Only pending tasks can be considered eligible.
            if (task.getStatus() != TaskStatus.PENDING) {
                continue;
            }

            // A task is eligible only when all its dependencies are completed.
            if (areDependenciesCompleted(task)) {
                eligibleTasks.add(task);
            }
        }

        // Keep the result deterministic and ordered by priority.
        eligibleTasks.sort(TASK_ORDER);

        return eligibleTasks;
    }

    /***
     * Adds a single task to the service and refreshes both the graph and the cached order.
     */
    public void addTask(Task task) {
        // Delegate to the batch version so the update logic stays in a single place.
        addTask(List.of(task));
    }

    /***
     * Adds a batch of tasks to the service.
     * The method updates the graph first and then refreshes the cached topological order.
     */
    public void addTask(Collection<Task> tasks) {
        // Ignore empty updates because there is nothing to apply.
        if (tasks.isEmpty()) {
            return;
        }

        // Update the graph with validation and cycle detection.
        updateGraph(tasks);

        // Refresh the cached execution order after the graph is valid.
        updateOT();
    }

    /***
     * Moves the given tasks from PENDING to IN_PROGRESS.
     */
    public void moveTasksToInProgress(Collection<String> taskIds) {
        // The argument is kept for backward compatibility, but the transition is applied globally.
        moveAllTasksWithStatus(TaskStatus.PENDING, TaskStatus.IN_PROGRESS);
    }

    /***
     * Moves every pending task to IN_PROGRESS.
     */
    public void moveTasksToInProgress() {
        // Delegate to the same global transition logic.
        moveAllTasksWithStatus(TaskStatus.PENDING, TaskStatus.IN_PROGRESS);
    }

    /***
     * Moves the given tasks from IN_PROGRESS to COMPLETED.
     */
    public void moveTasksToCompleted(Collection<String> taskIds) {
        // The argument is kept for backward compatibility, but the transition is applied globally.
        moveAllTasksWithStatus(TaskStatus.IN_PROGRESS, TaskStatus.COMPLETED);
    }

    /***
     * Moves every in-progress task to COMPLETED.
     */
    public void moveTasksToCompleted() {
        // Delegate to the same global transition logic.
        moveAllTasksWithStatus(TaskStatus.IN_PROGRESS, TaskStatus.COMPLETED);
    }

    /***
     * Builds a candidate graph, validates it, and commits it only if it is valid.
     */
    public void updateGraph(Collection<Task> newTasks) {
        // Work on copies first so a failing update does not corrupt the live state.
        Map<String, Task> candidateTasksById = new LinkedHashMap<>(tasksById);
        Map<String, Set<String>> candidateGraph = copyGraph(graph);

        for (Task task : newTasks) {
            // Reject duplicated ids before mutating the candidate state.
            if (candidateTasksById.containsKey(task.getId())) {
                throw new IllegalArgumentException("Duplicate task id detected: " + task.getId());
            }

            // Register the task in the candidate map.
            candidateTasksById.put(task.getId(), task);

            // Make sure the new node exists in the candidate graph.
            candidateGraph.putIfAbsent(task.getId(), new LinkedHashSet<>());
        }

        // Validate only the newly added tasks against the candidate state.
        validateDependencies(newTasks, candidateTasksById);

        for (Task task : newTasks) {
            for (String dependencyId : task.getDependencies()) {
                // The dependency unlocks the current task.
                candidateGraph.computeIfAbsent(dependencyId, ignored -> new LinkedHashSet<>()).add(task.getId());
            }
        }

        for (String taskId : candidateTasksById.keySet()) {
            // Guarantee that every task exists as a node in the graph.
            candidateGraph.putIfAbsent(taskId, new LinkedHashSet<>());
        }

        // Detect cycles before committing the new graph into the service state.
        buildTopologicalOrder(candidateTasksById, candidateGraph);

        // Commit the validated task map.
        tasksById.clear();
        tasksById.putAll(candidateTasksById);

        // Commit the validated graph.
        graph.clear();
        graph.putAll(candidateGraph);
    }

    /***
     * Recomputes and stores the cached topological order from the current service state.
     */
    public void updateOT() {
        // Rebuild the execution order from the current graph and task map.
        topologicalOrder = buildTopologicalOrder(tasksById, graph);
    }

    /***
     * Initializes the service from the caller input when the service is still empty.
     */
    public void initialize(Collection<Task> tasks) {
        // Only initialize from the caller input when the service has not been populated yet.
        if (tasksById.isEmpty() && graph.isEmpty() && !tasks.isEmpty()) {
            addTask(tasks);
        }
    }

    /***
     * Converts the dependency graph into a valid topological order using Kahn's algorithm.
     * The priority queue ensures that, when multiple tasks are ready, the highest priority is chosen first.
     */
    public List<Task> buildTopologicalOrder(Map<String, Task> candidateTasksById, Map<String, Set<String>> candidateGraph) {
        // Count how many incoming edges each task still has.
        Map<String, Integer> inDegree = new HashMap<>();

        for (String taskId : candidateTasksById.keySet()) {
            // Every task starts with zero unresolved dependencies.
            inDegree.put(taskId, 0);
        }

        for (Set<String> dependents : candidateGraph.values()) {
            for (String dependentTaskId : dependents) {
                // Every edge increases the incoming edge count of its target task.
                inDegree.put(dependentTaskId, inDegree.get(dependentTaskId) + 1);
            }
        }

        // Store the tasks that are currently ready to run.
        PriorityQueue<Task> availableTasks = new PriorityQueue<>(TASK_ORDER);

        for (Task task : candidateTasksById.values()) {
            // Tasks with no incoming edges can be processed immediately.
            if (inDegree.get(task.getId()) == 0) {
                availableTasks.add(task);
            }
        }

        // Keep the final topological order here.
        List<Task> orderedTasks = new ArrayList<>();

        while (!availableTasks.isEmpty()) {
            // Pick the next task according to priority.
            Task currentTask = availableTasks.poll();

            // Append the task to the final order.
            orderedTasks.add(currentTask);

            // Release every task that depends on the current one.
            Set<String> dependents = candidateGraph.get(currentTask.getId());

            if (dependents == null) {
                continue;
            }

            for (String dependentTaskId : dependents) {
                int remainingDependencies = inDegree.get(dependentTaskId) - 1;

                // Persist the new incoming edge count.
                inDegree.put(dependentTaskId, remainingDependencies);

                // A task becomes runnable when it has no unresolved dependencies left.
                if (remainingDependencies == 0) {
                    availableTasks.add(candidateTasksById.get(dependentTaskId));
                }
            }
        }

        // If not all tasks were processed, the graph contains a cycle.
        if (orderedTasks.size() != candidateTasksById.size()) {
            throw new IllegalArgumentException("Circular dependency detected");
        }

        return orderedTasks;
    }

    /***
     * Makes a deep copy of the adjacency list so candidate updates do not mutate the live graph.
     */
    public Map<String, Set<String>> copyGraph(Map<String, Set<String>> sourceGraph) {
        // Preserve insertion order for deterministic behavior.
        Map<String, Set<String>> copiedGraph = new LinkedHashMap<>();

        for (Map.Entry<String, Set<String>> entry : sourceGraph.entrySet()) {
            // Copy each adjacency set independently.
            copiedGraph.put(entry.getKey(), new LinkedHashSet<>(entry.getValue()));
        }

        return copiedGraph;
    }

    /***
     * Verifies that every dependency declared by every task exists in the same input set.
     */
    public void validateDependencies(Collection<Task> tasksToValidate, Map<String, Task> candidateTasksById) {
        // Inspect only the tasks that were just added.
        for (Task task : tasksToValidate) {
            for (String dependencyId : task.getDependencies()) {
                // Missing dependencies are not allowed.
                if (!candidateTasksById.containsKey(dependencyId)) {
                    throw new IllegalArgumentException("Missing dependency detected: " + dependencyId);
                }
            }
        }
    }

    /***
     * Checks whether all dependencies of the given task are already completed.
     */
    public boolean areDependenciesCompleted(Task task) {
        // Inspect each dependency and stop at the first unfinished one.
        for (String dependencyId : task.getDependencies()) {
            Task dependency = tasksById.get(dependencyId);

            // A single unfinished dependency makes the task ineligible.
            if (dependency.getStatus() != TaskStatus.COMPLETED) {
                return false;
            }
        }

        return true;
    }

    /***
     * Applies a bulk status transition to every task currently in the expected source state.
     */
    public void moveAllTasksWithStatus(TaskStatus sourceStatus, TaskStatus targetStatus) {
        // Iterate over the current in-memory task registry.
        for (Task task : tasksById.values()) {
            // Only tasks in the expected source state should be upgraded.
            if (task.getStatus() == sourceStatus) {
                task.setStatus(targetStatus);
            }
        }
    }
}
