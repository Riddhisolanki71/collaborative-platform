
package com.collabplatform.service;

import com.collabplatform.entity.*;
import com.collabplatform.entity.enums.NotificationType;
import com.collabplatform.exception.ForbiddenException;
import com.collabplatform.repository.NotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private WebSocketEventPublisher eventPublisher;

    @InjectMocks
    private NotificationService notificationService;

    private User recipient;
    private User owner;
    private Project project;
    private Task task;
    private Notification notification;

    @BeforeEach
    void setUp() {
        recipient = User.builder()
                .id(1L)
                .name("Recipient")
                .email("recipient@example.com")
                .passwordHash("hash")
                .build();

        owner = User.builder()
                .id(2L)
                .name("Owner")
                .email("owner@example.com")
                .passwordHash("hash")
                .build();

        project = Project.builder()
                .id(10L)
                .name("Test Project")
                .description("Description")
                .owner(owner)
                .build();

        task = Task.builder()
                .id(50L)
                .project(project)
                .title("Test Task")
                .creator(owner)
                .build();

        notification = Notification.builder()
                .id(100L)
                .recipient(recipient)
                .project(project)
                .task(task)
                .type(NotificationType.TASK_ASSIGNED)
                .message("A task was assigned to you")
                .read(false)
                .build();
    }

    @Test
    void notifySavesNotification() {
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation -> {
                    Notification saved = invocation.getArgument(0);
                    saved.setId(100L);
                    return saved;
                });

        notificationService.notify(
                recipient, project, task,
                NotificationType.TASK_ASSIGNED,
                "A task was assigned to you"
        );

        verify(notificationRepository).save(argThat(saved ->
                saved.getRecipient().equals(recipient)
                        && saved.getProject().equals(project)
                        && saved.getTask().equals(task)
                        && saved.getType() == NotificationType.TASK_ASSIGNED
                        && !saved.isRead()
        ));
    }

    @Test
    void notifyPublishesNotificationToCorrectUser() {
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation -> {
                    Notification saved = invocation.getArgument(0);
                    saved.setId(100L);
                    return saved;
                });

        notificationService.notify(
                recipient, project, task,
                NotificationType.TASK_ASSIGNED,
                "Task assigned"
        );

        verify(eventPublisher).publishNotification(
                eq(1L), any()
        );
    }

    @Test
    void notifySupportsNotificationWithoutTask() {
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation -> {
                    Notification saved = invocation.getArgument(0);
                    saved.setId(101L);
                    return saved;
                });

        notificationService.notify(
                recipient, project, null,
                NotificationType.COMMENT_ADDED,
                "Project notification"
        );

        verify(notificationRepository).save(argThat(saved ->
                saved.getTask() == null
        ));

        verify(eventPublisher).publishNotification(eq(1L), any());
    }

    @Test
    void listForUserReturnsNotifications() {
        when(notificationRepository
                .findByRecipientIdOrderByCreatedAtDesc(1L))
                .thenReturn(List.of(notification));

        List<?> result = notificationService.listForUser(1L);

        assertThat(result).hasSize(1);
    }

    @Test
    void listForUserReturnsEmptyListWhenNoNotificationsExist() {
        when(notificationRepository
                .findByRecipientIdOrderByCreatedAtDesc(1L))
                .thenReturn(List.of());

        List<?> result = notificationService.listForUser(1L);

        assertThat(result).isEmpty();
    }

    @Test
    void unreadCountReturnsRepositoryCount() {
        when(notificationRepository
                .countByRecipientIdAndReadFalse(1L))
                .thenReturn(5L);

        assertThat(notificationService.unreadCount(1L)).isEqualTo(5L);
    }

    @Test
    void unreadCountReturnsZeroWhenNoUnreadNotificationsExist() {
        when(notificationRepository
                .countByRecipientIdAndReadFalse(1L))
                .thenReturn(0L);

        assertThat(notificationService.unreadCount(1L)).isZero();
    }

    @Test
    void markReadUpdatesNotificationForItsRecipient() {
        when(notificationRepository.findById(100L))
                .thenReturn(Optional.of(notification));

        notificationService.markRead(100L, 1L);

        assertThat(notification.isRead()).isTrue();
        verify(notificationRepository).save(notification);
    }

    @Test
    void markReadRejectsAnotherUsersNotification() {
        when(notificationRepository.findById(100L))
                .thenReturn(Optional.of(notification));

        assertThatThrownBy(() ->
                notificationService.markRead(100L, 99L))
                .isInstanceOf(ForbiddenException.class);

        verify(notificationRepository, never())
                .save(any(Notification.class));
    }

    @Test
    void markReadRejectsMissingNotification() {
        when(notificationRepository.findById(999L))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                notificationService.markRead(999L, 1L))
                .isInstanceOf(ForbiddenException.class);

        verify(notificationRepository, never())
                .save(any(Notification.class));
    }
}
