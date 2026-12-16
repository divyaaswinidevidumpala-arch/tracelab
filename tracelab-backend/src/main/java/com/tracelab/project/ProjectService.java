package com.tracelab.project;

import java.util.List;

import com.tracelab.user.User;
import com.tracelab.user.UserRepository;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {
    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;

    public ProjectService(ProjectRepository projectRepository, UserRepository userRepository) {
        this.projectRepository = projectRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public ProjectResponse create(ProjectRequest request, String email) {
        User owner = findOwner(email);
        Project project = new Project(
                request.name().trim(),
                normalizeDescription(request.description()),
                owner
        );
        return ProjectResponse.from(projectRepository.save(project));
    }

    @Transactional(readOnly = true)
    public List<ProjectResponse> findAll(String email) {
        User owner = findOwner(email);
        return projectRepository.findByOwnerOrderByUpdatedAtDesc(owner).stream()
                .map(ProjectResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public ProjectResponse findById(Long id, String email) {
        User owner = findOwner(email);
        Project project = projectRepository.findByIdAndOwner(id, owner)
                .orElseThrow(ProjectNotFoundException::new);
        return ProjectResponse.from(project);
    }

    @Transactional
    public ProjectResponse update(Long id, ProjectRequest request, String email) {
        User owner = findOwner(email);
        Project project = projectRepository.findByIdAndOwner(id, owner)
                .orElseThrow(ProjectNotFoundException::new);
        project.update(request.name().trim(), normalizeDescription(request.description()));
        return ProjectResponse.from(projectRepository.save(project));
    }

    @Transactional
    public void delete(Long id, String email) {
        User owner = findOwner(email);
        Project project = projectRepository.findByIdAndOwner(id, owner)
                .orElseThrow(ProjectNotFoundException::new);
        projectRepository.delete(project);
    }

    private User findOwner(String email) {
        return userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new UsernameNotFoundException("Authenticated user was not found"));
    }

    private String normalizeDescription(String description) {
        if (description == null) {
            return null;
        }
        String normalized = description.trim();
        return normalized.isEmpty() ? null : normalized;
    }
}
