
package com.collabplatform.service;

import com.collabplatform.dto.ws.WsEventType;
import com.collabplatform.dto.task.*;
import com.collabplatform.entity.*;
import com.collabplatform.entity.enums.*;
import com.collabplatform.exception.BadRequestException;
import com.collabplatform.exception.ConflictException;
import com.collabplatform.exception.ForbiddenException;
import com.collabplatform.exception.ResourceNotFoundException;
import com.collabplatform.repository.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TaskServiceTest {

    @Mock private TaskRepository taskRepository;
    @Mock private ProjectMemberRepository projectMemberRepository;
    @Mock private ActivityRepository activityRepository;
    @Mock private UserRepository userRepository;
    @Mock private ProjectService projectService;
    @Mock private ActivityService activityService;
    @Mock private NotificationService notificationService;
    @Mock private WebSocketEventPublisher eventPublisher;

    @InjectMocks
    private TaskService taskService;

    private User owner;
    private User assignee;
    private Project project;
    private ProjectMember membership;
    private Task task;

    @BeforeEach
    void setUp() {

        owner = User.builder()
                .id(1L)
                .name("Owner")
                .email("owner@example.com")
                .passwordHash("hash")
                .build();

        assignee = User.builder()
                .id(2L)
                .name("Assignee")
                .email("assignee@example.com")
                .passwordHash("hash")
                .build();

        project = Project.builder()
                .id(10L)
                .name("Project")
                .description("Test project")
                .owner(owner)
                .build();

        membership = ProjectMember.builder()
                .id(100L)
                .project(project)
                .user(owner)
                .role(ProjectRole.OWNER)
                .build();

        task = Task.builder()
                .id(50L)
                .project(project)
                .title("Test task")
                .description("Task description")
                .status(TaskStatus.TODO)
                .priority(Priority.MEDIUM)
                .creator(owner)
                .version(0L)
                .build();
    }

    @Test
    void findTaskReturnsExistingTask() {

        when(taskRepository.findById(50L))
                .thenReturn(Optional.of(task));

        taskService.findTaskOrThrow(50L);

        verify(taskRepository).findById(50L);
    }

    @Test
    void findTaskThrowsWhenTaskDoesNotExist() {

        when(taskRepository.findById(99L))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> taskService.findTaskOrThrow(99L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void createTaskUsesDefaultMediumPriority() {

        when(projectService.findProjectOrThrow(10L))
                .thenReturn(project);

        when(projectService.requireMembership(10L, 1L))
                .thenReturn(membership);

        when(taskRepository.save(any(Task.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TaskRequest request = new TaskRequest();
        request.setTitle("New task");
        request.setDescription("Created in test");

        taskService.createTask(10L, request, 1L);

        verify(taskRepository).save(argThat(saved ->
                saved.getPriority() == Priority.MEDIUM
                        && saved.getStatus() == TaskStatus.TODO
                        && saved.getCreator().equals(owner)
        ));

        verify(activityService).record(
                eq(project),
                eq(owner),
                any(Task.class),
                eq(ActivityType.TASK_CREATED),
                anyString()
        );

        verify(eventPublisher).publishToProject(
                eq(10L),
                eq(WsEventType.TASK_CREATED),
                any()
        );
    }

    @Test
    void createTaskRejectsAssigneeWhoIsNotProjectMember() {

        when(projectService.findProjectOrThrow(10L))
                .thenReturn(project);

        when(projectService.requireMembership(10L, 1L))
                .thenReturn(membership);

        when(userRepository.findById(2L))
                .thenReturn(Optional.of(assignee));

        when(projectMemberRepository.existsByProjectIdAndUserId(10L, 2L))
                .thenReturn(false);

        TaskRequest request = new TaskRequest();
        request.setTitle("Invalid assignment");
        request.setAssigneeId(2L);

        assertThatThrownBy(() ->
                taskService.createTask(10L, request, 1L))
                .isInstanceOf(BadRequestException.class);

        verify(taskRepository, never()).save(any(Task.class));
    }

    @Test
    void changeStatusRejectsStaleVersion() {

        when(taskRepository.findById(50L))
                .thenReturn(Optional.of(task));

        when(projectService.requireMembership(10L, 1L))
                .thenReturn(membership);

        TaskStatusUpdateRequest request =
                new TaskStatusUpdateRequest();

        request.setStatus(TaskStatus.IN_PROGRESS);
        request.setVersion(5L);

        assertThatThrownBy(() ->
                taskService.changeStatus(50L, request, 1L))
                .isInstanceOf(ConflictException.class);

        verify(taskRepository, never())
                .saveAndFlush(any(Task.class));
    }

    @Test
    void changeStatusDoesNothingWhenStatusIsUnchanged() {

        when(taskRepository.findById(50L))
                .thenReturn(Optional.of(task));

        when(projectService.requireMembership(10L, 1L))
                .thenReturn(membership);

        TaskStatusUpdateRequest request =
                new TaskStatusUpdateRequest();

        request.setStatus(TaskStatus.TODO);
        request.setVersion(0L);

        taskService.changeStatus(50L, request, 1L);

        verify(taskRepository, never())
                .saveAndFlush(any(Task.class));

        verify(activityService, never()).record(
                any(),
                any(),
                any(),
                any(),
                anyString()
        );

        verify(eventPublisher, never()).publishToProject(
                anyLong(),
                any(),
                any()
        );
    }

    @Test
    void completingTaskRecordsCompletionActivityAndNotifiesAssignee() {

        task.setAssignee(assignee);

        when(taskRepository.findById(50L))
                .thenReturn(Optional.of(task));

        when(projectService.requireMembership(10L, 1L))
                .thenReturn(membership);

        // IMPORTANT: Mock saveAndFlush because TaskService now uses it.
        when(taskRepository.saveAndFlush(any(Task.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TaskStatusUpdateRequest request =
                new TaskStatusUpdateRequest();

        request.setStatus(TaskStatus.DONE);
        request.setVersion(0L);

        taskService.changeStatus(50L, request, 1L);

        verify(taskRepository).saveAndFlush(task);

        verify(activityService, times(2)).record(
                eq(project),
                eq(owner),
                eq(task),
                any(ActivityType.class),
                anyString()
        );

        verify(notificationService).notify(
                eq(assignee),
                eq(project),
                eq(task),
                eq(NotificationType.TASK_STATUS_CHANGED),
                anyString()
        );

        verify(eventPublisher).publishToProject(
                eq(10L),
                eq(WsEventType.TASK_STATUS_CHANGED),
                any()
        );
    }

    @Test
    void assigningSameUserDoesNotCreateDuplicateActivity() {

        task.setAssignee(assignee);

        when(taskRepository.findById(50L))
                .thenReturn(Optional.of(task));

        when(projectService.requireMembership(10L, 1L))
                .thenReturn(membership);

        when(userRepository.findById(2L))
                .thenReturn(Optional.of(assignee));

        when(projectMemberRepository.existsByProjectIdAndUserId(10L, 2L))
                .thenReturn(true);

        TaskAssignRequest request = new TaskAssignRequest();
        request.setAssigneeId(2L);

        taskService.assignTask(50L, request, 1L);

        verify(taskRepository, never())
                .saveAndFlush(any(Task.class));

        verify(activityService, never()).record(
                any(),
                any(),
                any(),
                any(),
                anyString()
        );

        verify(notificationService, never()).notify(
                any(),
                any(),
                any(),
                any(),
                anyString()
        );
    }

    @Test
    void assignTaskRejectsNonMemberAssignee() {

        when(taskRepository.findById(50L))
                .thenReturn(Optional.of(task));

        when(projectService.requireMembership(10L, 1L))
                .thenReturn(membership);

        when(userRepository.findById(2L))
                .thenReturn(Optional.of(assignee));

        when(projectMemberRepository.existsByProjectIdAndUserId(10L, 2L))
                .thenReturn(false);

        TaskAssignRequest request = new TaskAssignRequest();
        request.setAssigneeId(2L);

        assertThatThrownBy(() ->
                taskService.assignTask(50L, request, 1L))
                .isInstanceOf(BadRequestException.class);

        verify(taskRepository, never())
                .saveAndFlush(any(Task.class));
    }

    @Test
    void taskCreatorCanDeleteOwnTask() {

        when(taskRepository.findById(50L))
                .thenReturn(Optional.of(task));

        when(projectService.requireMembership(10L, 1L))
                .thenReturn(membership);

        taskService.deleteTask(50L, 1L);

        verify(activityRepository)
                .detachTaskFromActivities(50L);

        verify(taskRepository).delete(task);

        verify(eventPublisher).publishToProject(
                10L,
                WsEventType.TASK_DELETED,
                50L
        );
    }

    @Test
    void ordinaryMemberCannotDeleteAnotherUsersTask() {

        User anotherUser = User.builder()
                .id(3L)
                .name("Another user")
                .email("another@example.com")
                .passwordHash("hash")
                .build();

        ProjectMember ordinaryMembership = ProjectMember.builder()
                .project(project)
                .user(anotherUser)
                .role(ProjectRole.MEMBER)
                .build();

        when(taskRepository.findById(50L))
                .thenReturn(Optional.of(task));

        when(projectService.requireMembership(10L, 3L))
                .thenReturn(ordinaryMembership);

        doThrow(new ForbiddenException("Admin or owner required"))
                .when(projectService)
                .requireAdminOrOwner(ordinaryMembership);

        assertThatThrownBy(() ->
                taskService.deleteTask(50L, 3L))
                .isInstanceOf(ForbiddenException.class);

        verify(taskRepository, never())
                .delete(any(Task.class));

        verify(activityRepository, never())
                .detachTaskFromActivities(anyLong());
    }
}
