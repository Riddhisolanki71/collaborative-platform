
package com.collabplatform.service;
import com.collabplatform.dto.ws.WsEventType;
import com.collabplatform.dto.comment.CommentRequest;
import com.collabplatform.entity.*;
import com.collabplatform.entity.enums.*;
import com.collabplatform.exception.ForbiddenException;
import com.collabplatform.repository.CommentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CommentServiceTest {

    @Mock private CommentRepository commentRepository;
    @Mock private ProjectService projectService;
    @Mock private TaskService taskService;
    @Mock private ActivityService activityService;
    @Mock private NotificationService notificationService;
    @Mock private WebSocketEventPublisher eventPublisher;

    @InjectMocks
    private CommentService commentService;

    private User author;
    private User creator;
    private User assignee;
    private Project project;
    private Task task;
    private ProjectMember membership;

    @BeforeEach
    void setUp() {
        author = User.builder()
                .id(1L).name("Author")
                .email("author@example.com")
                .passwordHash("hash").build();

        creator = User.builder()
                .id(2L).name("Creator")
                .email("creator@example.com")
                .passwordHash("hash").build();

        assignee = User.builder()
                .id(3L).name("Assignee")
                .email("assignee@example.com")
                .passwordHash("hash").build();

        project = Project.builder()
                .id(10L).name("Project")
                .description("Test project")
                .owner(creator).build();

        task = Task.builder()
                .id(50L).project(project)
                .title("Test task")
                .description("Description")
                .creator(creator)
                .status(TaskStatus.TODO)
                .priority(Priority.MEDIUM)
                .build();

        membership = ProjectMember.builder()
                .id(100L).project(project)
                .user(author).role(ProjectRole.MEMBER).build();
    }

    @Test
    void addCommentSavesCommentAndPublishesEvent() {
        when(taskService.findTaskOrThrow(50L)).thenReturn(task);
        when(projectService.requireMembership(10L, 1L)).thenReturn(membership);
        when(commentRepository.save(any(Comment.class)))
                .thenAnswer(invocation -> {
                    Comment comment = invocation.getArgument(0);
                    comment.setId(200L);
                    return comment;
                });

        CommentRequest request = new CommentRequest();
        request.setContent("This is a test comment");

        var response = commentService.addComment(50L, request, 1L);

        assertThat(response).isNotNull();
        assertThat(response.getContent()).isEqualTo("This is a test comment");

        verify(commentRepository).save(argThat(comment ->
                comment.getTask().equals(task)
                        && comment.getAuthor().equals(author)
                        && comment.getContent().equals("This is a test comment")
        ));

        verify(eventPublisher).publishToProject(
                eq(10L), eq(WsEventType.COMMENT_ADDED), any()
        );
    }

    @Test
    void addCommentRecordsActivity() {
        when(taskService.findTaskOrThrow(50L)).thenReturn(task);
        when(projectService.requireMembership(10L, 1L)).thenReturn(membership);
        when(commentRepository.save(any(Comment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CommentRequest request = new CommentRequest();
        request.setContent("Activity test");

        commentService.addComment(50L, request, 1L);

        verify(activityService).record(
                eq(project), eq(author), eq(task),
                eq(ActivityType.COMMENT_ADDED), anyString()
        );
    }

    @Test
    void commentNotifiesDifferentTaskAssignee() {
        task.setAssignee(assignee);

        when(taskService.findTaskOrThrow(50L)).thenReturn(task);
        when(projectService.requireMembership(10L, 1L)).thenReturn(membership);
        when(commentRepository.save(any(Comment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CommentRequest request = new CommentRequest();
        request.setContent("Please review this");

        commentService.addComment(50L, request, 1L);

        verify(notificationService).notify(
                eq(assignee), eq(project), eq(task),
                eq(NotificationType.COMMENT_ADDED), anyString()
        );

        verify(notificationService, never()).notify(
                eq(author), any(), any(), any(), anyString()
        );
    }

    @Test
    void commentNotifiesDifferentTaskCreator() {
        // No assignee; creator is a different user from the author.
        task.setAssignee(null);

        when(taskService.findTaskOrThrow(50L)).thenReturn(task);
        when(projectService.requireMembership(10L, 1L)).thenReturn(membership);
        when(commentRepository.save(any(Comment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CommentRequest request = new CommentRequest();
        request.setContent("Creator notification test");

        commentService.addComment(50L, request, 1L);

        verify(notificationService).notify(
                eq(creator), eq(project), eq(task),
                eq(NotificationType.COMMENT_ADDED), anyString()
        );
    }

    @Test
    void creatorAndAssigneeReceiveOnlyOneNotificationWhenTheyAreSameUser() {
        task.setAssignee(creator);

        when(taskService.findTaskOrThrow(50L)).thenReturn(task);
        when(projectService.requireMembership(10L, 1L)).thenReturn(membership);
        when(commentRepository.save(any(Comment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CommentRequest request = new CommentRequest();
        request.setContent("Duplicate notification test");

        commentService.addComment(50L, request, 1L);

        verify(notificationService, times(1)).notify(
                eq(creator), eq(project), eq(task),
                eq(NotificationType.COMMENT_ADDED), anyString()
        );
    }

    @Test
    void listForTaskRejectsNonMember() {
        when(taskService.findTaskOrThrow(50L)).thenReturn(task);

        when(projectService.requireMembership(10L, 99L))
                .thenThrow(new ForbiddenException("Not a project member"));

        assertThatThrownBy(() -> commentService.listForTask(50L, 99L))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never())
                .findByTaskIdOrderByCreatedAtAsc(anyLong());
    }
}
