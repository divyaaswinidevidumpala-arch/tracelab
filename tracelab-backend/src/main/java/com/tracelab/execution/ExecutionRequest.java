package com.tracelab.execution;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record ExecutionRequest(
        @NotBlank @Size(max = 100000) String sourceCode,
        @Positive Long projectId
) {
}
