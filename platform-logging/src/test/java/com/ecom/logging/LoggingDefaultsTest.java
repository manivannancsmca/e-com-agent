package com.ecom.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;

import com.ecom.logging.sample.SampleOrderService;

/** Starts a small Spring Boot application, as a service would, and checks what the shared settings produce. */
@ExtendWith(OutputCaptureExtension.class)
class LoggingDefaultsTest {

    @Test
    void theConsoleIsReadableTextByDefault(CapturedOutput output) {
        runAndLog("Order created");

        assertThat(output).contains("INFO [demo-service,").contains("Order created").doesNotContain("\"@timestamp\"");
    }

    @Test
    void theLogbackConfigurationLoadsWithoutWarnings(CapturedOutput output) {
        runAndLog("Order created", "--LOG_DIRECTORY=" + Path.of("target", "test-logs", "warnings-test"));
        runAndLog("Order created", "--LOG_CONSOLE_FORMAT=ecs", "--LOG_FILE_ENABLED=false");

        // Logback prints its own problems, such as an appender it cannot find, as "... |-WARN in ..."
        assertThat(output).doesNotContain("|-WARN").doesNotContain("|-ERROR");
    }

    @Test
    void theConsoleIsJsonWhenLogConsoleFormatIsEcs(CapturedOutput output) {
        runAndLog("Order created", "--LOG_CONSOLE_FORMAT=ecs");

        assertThat(output)
                .contains("\"log\":{\"level\":\"INFO\",\"logger\":\"com.ecom.demo.OrderService\"}")
                .contains("\"name\":\"demo-service\"")
                .contains("\"environment\":\"development\"")
                .contains("\"message\":\"Order created\"");
    }

    @Test
    void theLogFileHoldsOneJsonObjectPerLine() throws IOException {
        Path directory = emptyDirectory("defaults-test");

        runAndLog("Payment failed", "--LOG_DIRECTORY=" + directory, "--APP_ENVIRONMENT=test");

        List<Path> files = jsonFiles(directory);
        assertThat(files).singleElement().satisfies(file -> assertThat(file.getFileName().toString())
                .matches("demo-service\\.\\d{4}-\\d{2}-\\d{2}\\.0\\.json"));
        List<String> lines = Files.readAllLines(files.getFirst());
        assertThat(lines).isNotEmpty().allMatch(line -> line.startsWith("{\"@timestamp\":") && line.endsWith("}"));
        assertThat(lines.getLast())
                .contains("\"message\":\"Payment failed\"")
                .contains("\"environment\":\"test\"")
                .contains("\"error\":{\"type\":\"java.lang.IllegalStateException\"")
                .contains("\"stack_trace\":\"java.lang.IllegalStateException: card declined");
    }

    /**
     * Alloy reads the files while they are written, so a full file must never be renamed (see ecom-logback-spring.xml):
     * the service continues in the next file, and every file only ever grows.
     */
    @Test
    void aFullLogFileIsNeverRenamedTheServiceContinuesInTheNextFile() throws Exception {
        Path directory = emptyDirectory("rotation-test");
        Map<Path, String> earlier = new HashMap<>();

        try (ConfigurableApplicationContext ignored =
                run("--LOG_DIRECTORY=" + directory, "--ecom.logging.file.max-file-size=1KB")) {
            var log = LoggerFactory.getLogger("com.ecom.demo.OrderService");
            for (int i = 0; i < 8; i++) {
                log.info("Order {} created {}", i, "x".repeat(300));
                Thread.sleep(70); // Logback checks the file size at most every 60 ms
                Map<Path, String> now = contents(directory);
                earlier.forEach((file, content) -> assertThat(now.get(file)).as(file + " was renamed or rewritten")
                        .isNotNull().startsWith(content));
                earlier = now;
            }
        }

        List<Path> files = jsonFiles(directory);
        assertThat(files).hasSizeGreaterThan(2);
        for (int n = 0; n < files.size(); n++) {
            assertThat(files.get(n).getFileName().toString()).endsWith("." + n + ".json");
        }
        String all = String.join("", contents(directory).values());
        for (int i = 0; i < 8; i++) {
            assertThat(all.split("Order " + i + " created", -1)).as("order " + i + " logged once").hasSize(2);
        }
    }

    @Test
    void containersWriteNoLogFile(CapturedOutput output) throws IOException {
        Path directory = emptyDirectory("no-file-test");

        runAndLog("Order created", "--LOG_DIRECTORY=" + directory, "--LOG_FILE_ENABLED=false");

        assertThat(output).contains("Order created");
        assertThat(jsonFiles(directory)).isEmpty();
    }

    @Test
    void aServicesOwnConfigurationWinsOverTheDefaults() {
        // logging-override-test.yml plays the part of a service's application.yml
        try (ConfigurableApplicationContext context = run("--spring.config.name=logging-override-test")) {
            assertThat(context.getEnvironment().getProperty("logging.structured.ecs.service.environment"))
                    .isEqualTo("staging");
            assertThat(context.getBean(LoggingAspectProperties.class).slowCallThreshold()).hasSeconds(30);
            // a value the service does not set still comes from the defaults
            assertThat(context.getEnvironment().getProperty("ecom.logging.file.max-file-size")).isEqualTo("20MB");
        }
    }

    @Test
    void servicesAreProxiedSoTheAspectLogsTheirCalls() {
        try (ConfigurableApplicationContext context = run()) {
            assertThat(AopUtils.isAopProxy(context.getBean(SampleOrderService.class))).isTrue();
            assertThat(context.getBean(LoggingAspectProperties.class).expectedExceptions())
                    .contains("com.ecom.common.exception.NotFoundException");
        }
    }

    @Test
    void theAspectCanBeSwitchedOff() {
        try (ConfigurableApplicationContext context = run("--ecom.logging.aspect.enabled=false")) {
            assertThat(context.getBeansOfType(LoggingAspect.class)).isEmpty();
            assertThat(AopUtils.isAopProxy(context.getBean(SampleOrderService.class))).isFalse();
        }
    }

    private void runAndLog(String message, String... args) {
        try (ConfigurableApplicationContext ignored = run(args)) {
            var log = LoggerFactory.getLogger("com.ecom.demo.OrderService");
            if (message.contains("failed")) {
                log.error(message, new IllegalStateException("card declined"));
            } else {
                log.info(message);
            }
        }
    }

    private static Path emptyDirectory(String name) throws IOException {
        Path directory = Path.of("target", "test-logs", name);
        if (Files.isDirectory(directory)) {
            for (Path file : jsonFiles(directory)) {
                Files.delete(file);
            }
        }
        return directory;
    }

    /** The JSON log files in the directory, in the order they were started (by date, then number). */
    private static List<Path> jsonFiles(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> file.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(LoggingDefaultsTest::dateAndNumber))
                    .toList();
        }
    }

    private static String dateAndNumber(Path file) {
        String[] parts = file.getFileName().toString().split("\\."); // demo-service, date, number, json
        return parts[1] + "." + "%09d".formatted(Integer.parseInt(parts[2]));
    }

    private static Map<Path, String> contents(Path directory) throws IOException {
        Map<Path, String> contents = new HashMap<>();
        for (Path file : jsonFiles(directory)) {
            contents.put(file, Files.readString(file));
        }
        return contents;
    }

    private static ConfigurableApplicationContext run(String... args) {
        return new SpringApplicationBuilder(DemoApplication.class)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .properties("spring.application.name=demo-service")
                .run(args);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(SampleOrderService.class)
    static class DemoApplication {
    }
}
