package com.tracelab.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;

import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(
        named = "tracelab.worker.integration-tests",
        matches = "true"
)
class DisposableExecutionWorkerTest {
    private final DockerExecutionWorker worker = new DockerExecutionWorker(
            JsonMapper.builder().build(),
            System.getenv().getOrDefault("TRACELAB_DOCKER_COMMAND", "docker"),
            System.getenv().getOrDefault(
                    "TRACELAB_EXECUTION_WORKER_IMAGE",
                    "tracelab-java-worker:dev"
            )
    );

    @Test
    void runsJavaInAnIsolatedWorkerAndCapturesJdiState() {
        WorkerExecutionResponse response = worker.execute("""
                public class Main {
                    public static void main(String[] args) {
                        int value = 42;
                        System.out.println("isolated " + value);
                    }
                }
                """);

        assertEquals(ExecutionStatus.SUCCESS, response.status());
        assertTrue(response.stdout().contains("isolated 42"));
        assertTrue(response.traceEvents().stream().anyMatch(event ->
                event.variablesJson().contains("\"value\":\"42\"")));
        assertTrue(response.traceEvents().stream().anyMatch(event ->
                event.callStackJson().contains("main@4")));
    }

    @Test
    void blocksNetworkAndHostFilesystemAccess() throws Exception {
        Path hostSecret = Files.createTempFile("tracelab-host-secret-", ".txt");
        Files.writeString(hostSecret, "host-secret");
        try {
            String hostSecretPath = hostSecret.toString()
                    .replace("\\", "\\\\")
                    .replace("\"", "\\\"");
            String source = """
                    import java.net.InetSocketAddress;
                    import java.net.Socket;
                    import java.nio.file.Files;
                    import java.nio.file.Path;
                    public class Main {
                        public static void main(String[] args) {
                            try (Socket socket = new Socket()) {
                                socket.connect(new InetSocketAddress("192.0.2.1", 80), 1000);
                                System.out.println("NETWORK_REACHABLE");
                            } catch (Exception exception) {
                                System.out.println("NETWORK_BLOCKED");
                            }
                            try {
                                Files.readString(Path.of("%s"));
                                System.out.println("HOST_FILE_VISIBLE");
                            } catch (Exception exception) {
                                System.out.println("HOST_FILE_HIDDEN");
                            }
                            try {
                                Files.writeString(Path.of("/tracelab-worker-probe"), "write");
                                System.out.println("ROOT_WRITABLE");
                            } catch (Exception exception) {
                                System.out.println("ROOT_READ_ONLY");
                            }
                        }
                    }
                    """.formatted(hostSecretPath);

            WorkerExecutionResponse response = worker.execute(source);

            assertEquals(ExecutionStatus.SUCCESS, response.status());
            assertTrue(response.stdout().contains("NETWORK_BLOCKED"));
            assertTrue(response.stdout().contains("HOST_FILE_HIDDEN"));
            assertTrue(response.stdout().contains("ROOT_READ_ONLY"));
        } finally {
            Files.deleteIfExists(hostSecret);
        }
    }

    @Test
    void enforcesCpuMemoryAndProcessLimits() {
        WorkerExecutionResponse response = worker.execute("""
                import java.nio.file.Files;
                import java.nio.file.Path;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        String cpu;
                        if (Files.exists(Path.of("/sys/fs/cgroup/cpu.max"))) {
                            cpu = Files.readString(Path.of("/sys/fs/cgroup/cpu.max")).trim();
                        } else {
                            String quota = Files.readString(
                                    Path.of("/sys/fs/cgroup/cpu/cpu.cfs_quota_us")
                            ).trim();
                            String period = Files.readString(
                                    Path.of("/sys/fs/cgroup/cpu/cpu.cfs_period_us")
                            ).trim();
                            cpu = quota + " " + period;
                        }
                        String[] cpuValues = cpu.split("\\\\s+");
                        double cpus = Double.parseDouble(cpuValues[0])
                                / Double.parseDouble(cpuValues[1]);
                        System.out.println(cpus > 0.0 && cpus <= 1.0
                                ? "CPU_LIMIT_OK" : "CPU_LIMIT_MISSING");

                        Path memoryPath = Path.of("/sys/fs/cgroup/memory.max");
                        if (!Files.exists(memoryPath)) {
                            memoryPath = Path.of("/sys/fs/cgroup/memory/memory.limit_in_bytes");
                        }
                        long memory = Long.parseLong(Files.readString(memoryPath).trim());
                        System.out.println(memory > 0 && memory <= 536870912
                                ? "MEMORY_LIMIT_OK" : "MEMORY_LIMIT_MISSING");

                        Path pidsPath = Path.of("/sys/fs/cgroup/pids.max");
                        if (!Files.exists(pidsPath)) {
                            pidsPath = Path.of("/sys/fs/cgroup/pids/pids.max");
                        }
                        int pids = Integer.parseInt(Files.readString(pidsPath).trim());
                        System.out.println(pids > 0 && pids <= 64
                                ? "PIDS_LIMIT_OK" : "PIDS_LIMIT_MISSING");
                    }
                }
                """);

        assertEquals(ExecutionStatus.SUCCESS, response.status());
        assertTrue(response.stdout().contains("CPU_LIMIT_OK"));
        assertTrue(response.stdout().contains("MEMORY_LIMIT_OK"));
        assertTrue(response.stdout().contains("PIDS_LIMIT_OK"));
    }

    @Test
    void reportsTimeoutAndTerminatesTheWorkerContainer() {
        WorkerExecutionResponse response = worker.execute("""
                public class Main {
                    public static void main(String[] args) {
                        while (true) {
                            Thread.onSpinWait();
                        }
                    }
                }
                """);

        assertEquals(ExecutionStatus.TIMED_OUT, response.status(), response.toString());
    }
}
