/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitleserver;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;

import ch.qos.logback.classic.AsyncAppender;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;

/**
 * Guards a real failure on TITAN: when nobody reads the server's console, the pipe fills, and a synchronous log line
 * then blocks the request that wrote it, and every later one, for ever. Console logging must never block.
 */
@SpringBootTest(properties = "openai.key-file=src/test/resources/test-api-key.txt")
class ConsoleLoggingTest {

    @Test
    void everyConsoleAppenderIsAsynchronousAndNeverBlocks() {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        List<Appender<ILoggingEvent>> appenders = new ArrayList<>();
        root.iteratorForAppenders().forEachRemaining(appenders::add);

        assertThat(appenders).isNotEmpty().allSatisfy(appender -> {
            assertThat(appender).isInstanceOf(AsyncAppender.class);
            assertThat(((AsyncAppender) appender).isNeverBlock()).isTrue();
        });
    }
}
