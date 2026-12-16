package com.tracelab.project;

import java.util.List;
import java.util.Optional;

import com.tracelab.user.User;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectRepository extends JpaRepository<Project, Long> {
    List<Project> findByOwnerOrderByUpdatedAtDesc(User owner);

    Optional<Project> findByIdAndOwner(Long id, User owner);
}
