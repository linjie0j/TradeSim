package com.tradesim.market.sync.process;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

class MarketDataProcessConfigurationTest {

    @TempDir
    Path temp;

    @Test
    void bindsApplicationYamlWithoutStartingPythonOrCreatingDirectories() throws IOException {
        Path missing = temp.resolve("unconfigured Python");
        try (var context = createContext(Map.of(
                "TRADESIM_PYTHON_EXECUTABLE", missing.resolve("python.exe").toString(),
                "TRADESIM_MARKET_DATA_WORKING_DIRECTORY", missing.toString(),
                "TRADESIM_MARKET_DATA_SCRIPT_PATH", "missing collector.py",
                "TRADESIM_MARKET_DATA_OUTPUT_DIRECTORY", missing.resolve("output").toString(),
                "TRADESIM_MARKET_DATA_LOG_DIRECTORY", missing.resolve("logs").toString(),
                "TRADESIM_MARKET_DATA_PROCESS_TIMEOUT", "45s"))) {
            var properties = context.getBean(MarketDataProcessProperties.class);
            assertEquals(missing.resolve("python.exe").toString(), properties.getPythonExecutable());
            assertEquals(missing, properties.getWorkingDirectory());
            assertEquals(Path.of("missing collector.py"), properties.getScriptPath());
            assertEquals(missing.resolve("output"), properties.getOutputDirectory());
            assertEquals(missing.resolve("logs"), properties.getLogDirectory());
            assertEquals(Duration.ofSeconds(45), properties.getProcessTimeout());
            assertNotNull(context.getBean(PythonCollectorProcessRunner.class));
            assertFalse(Files.exists(missing));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "tradesim.market-data.help-smoke", matches = "true")
    void startsRealCollectorHelpViaConfiguredProcessBuilder() throws IOException {
        Path output = temp.resolve("unused output");
        Map<String, Object> environment = new HashMap<>(System.getenv());
        environment.put("TRADESIM_MARKET_DATA_LOG_DIRECTORY", temp.resolve("help logs").toString());
        environment.put("TRADESIM_MARKET_DATA_OUTPUT_DIRECTORY", output.toString());
        try (var context = createContext(environment)) {
            var properties = context.getBean(MarketDataProcessProperties.class);
            assertEquals(System.getenv("TRADESIM_PYTHON_EXECUTABLE"), properties.getPythonExecutable());
            var result = context.getBean(PythonCollectorProcessRunner.class).runHelp();
            String help = Files.readString(result.logFile());
            System.out.printf("Python: %s%nWorking directory: %s%nScript: %s%nExit code: %d%n%s%n",
                    properties.getPythonExecutable(), properties.getWorkingDirectory(), properties.getScriptPath(),
                    result.exitCode(), help);
            assertEquals(0, result.exitCode(), help);
            assertTrue(help.contains("证券基础信息"), help);
            for (String command : new String[]{"stock-basic", "trade-calendar", "daily"}) {
                assertTrue(help.contains(command), help);
            }
            assertFalse(Files.exists(output));
        }
    }

    private static AnnotationConfigApplicationContext createContext(Map<String, Object> overrides) throws IOException {
        var sources = new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"));
        var context = new AnnotationConfigApplicationContext();
        try {
            sources.forEach(context.getEnvironment().getPropertySources()::addLast);
            var propertySources = context.getEnvironment().getPropertySources();
            String environmentName = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
            propertySources.replace(environmentName, new SystemEnvironmentPropertySource(environmentName, overrides));
            context.register(PropertiesBinding.class, MarketDataProcessProperties.class, PythonCollectorProcessRunner.class);
            context.refresh();
            return context;
        } catch (RuntimeException exception) {
            context.close();
            throw exception;
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties
    static class PropertiesBinding {
    }
}
