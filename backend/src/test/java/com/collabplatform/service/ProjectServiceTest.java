
package com.collabplatform.service;

import com.collabplatform.dto.project.ProjectMemberRequest;
import com.collabplatform.entity.Project;
import com.collabplatform.entity.ProjectMember;
import com.collabplatform.entity.User;
import com.collabplatform.entity.enums.ProjectRole;
import com.collabplatform.exception.BadRequestException;
import com.collabplatform.exception.ConflictException;
import com.collabplatform.exception.ForbiddenException;
import com.collabplatform.exception.ResourceNotFoundException;
import com.collabplatform.repository.ProjectMemberRepository;
import com.collabplatform.repository.ProjectRepository;
import com.collabplatform.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProjectServiceTest {

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private ProjectMemberRepository projectMemberRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ActivityService activityService;

    @Mock
    private WebSocketEventPublisher eventPublisher;

    @InjectMocks
    private ProjectService projectService;

    private User owner;
    private Project project;
    private ProjectMember ownerMembership;

    @BeforeEach
    void setUp() {
        owner = User.builder()
                .id(1L)
                .name("Project Owner")
                .email("owner@example.com")
                .passwordHash("hashed-password")
                .build();

        project = Project.builder()
                .id(10L)
                .name("Test Project")
                .description("Project description")
                .owner(owner)
                .build();

        ownerMembership = ProjectMember.builder()
                .id(100L)
                .project(project)
                .user(owner)
                .role(ProjectRole.OWNER)
                .build();
    }

    @Test
    void findProjectReturnsExistingProject() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(project));

        Project result = projectService.findProjectOrThrow(10L);

        assertThat(result).isSameAs(project);
    }

    @Test
    void findProjectThrowsWhenProjectDoesNotExist() {
        when(projectRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectService.findProjectOrThrow(99L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void requireMembershipReturnsExistingMembership() {
        when(projectMemberRepository.findByProjectIdAndUserId(10L, 1L))
                .thenReturn(Optional.of(ownerMembership));

        ProjectMember result = projectService.requireMembership(10L, 1L);

        assertThat(result).isSameAs(ownerMembership);
    }

    @Test
    void requireMembershipRejectsNonMember() {
        when(projectMemberRepository.findByProjectIdAndUserId(10L, 99L))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectService.requireMembership(10L, 99L))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void memberRoleCannotPerformAdminActions() {
        ProjectMember member = ProjectMember.builder()
                .project(project)
                .user(owner)
                .role(ProjectRole.MEMBER)
                .build();

        assertThatThrownBy(() -> projectService.requireAdminOrOwner(member))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void ownerCanPerformAdminActions() {
        projectService.requireAdminOrOwner(ownerMembership);
    }

    @Test
    void createProjectRejectsUnknownOwner() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectService.createProject(
                new com.collabplatform.dto.project.ProjectRequest(), 99L))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(projectRepository, never()).save(any(Project.class));
    }

    @Test
    void deleteProjectRejectsNonOwner() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(project));

        assertThatThrownBy(() -> projectService.deleteProject(10L, 99L))
                .isInstanceOf(ForbiddenException.class);

        verify(projectRepository, never()).delete(any(Project.class));
    }

    @Test
    void removeMemberRejectsRemovingProjectOwner() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(project));
        when(projectMemberRepository.findByProjectIdAndUserId(10L, 1L))
                .thenReturn(Optional.of(ownerMembership));

        assertThatThrownBy(() -> projectService.removeMember(10L, 1L, 1L))
                .isInstanceOf(BadRequestException.class);

        verify(projectMemberRepository, never()).delete(any(ProjectMember.class));
    }
}
