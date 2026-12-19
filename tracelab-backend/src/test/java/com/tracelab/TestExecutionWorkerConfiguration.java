package com.tracelab;

import com.tracelab.execution.ExecutionWorker;
import com.tracelab.execution.worker.ExecutionWorkerMain;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration
public class TestExecutionWorkerConfiguration {
    @Bean
    @Primary
    ExecutionWorker localTestExecutionWorker() {
        return ExecutionWorkerMain::executeSource;
    }
}
