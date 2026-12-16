package com.tracelab.execution;

import java.util.List;
import java.util.Optional;

import com.tracelab.user.User;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExecutionRepository extends JpaRepository<Execution, Long> {
    List<Execution> findByOwnerOrderByStartedAtDesc(User owner);

    Optional<Execution> findByIdAndOwner(Long id, User owner);
}
