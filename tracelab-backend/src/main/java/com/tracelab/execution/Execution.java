package com.tracelab.execution;

import java.time.Instant;

import com.tracelab.project.Project;
import com.tracelab.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

@Entity
@Table(name = "executions")
public class Execution {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Lob
    @Column(nullable = false)
    private String sourceCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ExecutionStatus status;

    @Lob
    @Column(nullable = false)
    private String stdout;

    @Lob
    @Column(nullable = false)
    private String stderr;

    @Column(name = "exit_code")
    private Integer exitCode;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id")
    private Project project;

    protected Execution() {
    }

    public Execution(String sourceCode, ExecutionStatus status, User owner, Project project) {
        this.sourceCode = sourceCode;
        this.status = status;
        this.stdout = "";
        this.stderr = "";
        this.owner = owner;
        this.project = project;
    }

    @PrePersist
    void onCreate() {
        startedAt = Instant.now();
        if (stdout == null) {
            stdout = "";
        }
        if (stderr == null) {
            stderr = "";
        }
    }

    public void complete(ExecutionStatus status, String stdout, String stderr, Integer exitCode) {
        this.status = status;
        this.stdout = stdout;
        this.stderr = stderr;
        this.exitCode = exitCode;
        this.completedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getSourceCode() {
        return sourceCode;
    }

    public ExecutionStatus getStatus() {
        return status;
    }

    public String getStdout() {
        return stdout;
    }

    public String getStderr() {
        return stderr;
    }

    public Integer getExitCode() {
        return exitCode;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public User getOwner() {
        return owner;
    }

    public Project getProject() {
        return project;
    }
}
