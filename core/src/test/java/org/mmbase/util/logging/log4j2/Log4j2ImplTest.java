/*
This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.util.logging.log4j2;

import java.io.StringWriter;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.WriterAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mmbase.util.ResourceLoader;
import org.mmbase.util.logging.Level;

import static org.junit.Assert.*;

/**
 * @author Michiel Meeuwissen
 */
public class Log4j2ImplTest {

    private static final String APPENDER = "test-writer";
    private final StringWriter writer = new StringWriter();

    @Before
    public void setUp() {
        LoggerContext context = (LoggerContext) LogManager.getContext(Log4j2Impl.class.getClassLoader(), false);
        Configuration config = context.getConfiguration();
        PatternLayout layout = PatternLayout.newBuilder().withConfiguration(config).withPattern("%p %c %m%n").build();
        WriterAppender appender = WriterAppender.newBuilder().setName(APPENDER).setLayout(layout).setTarget(writer).build();
        appender.start();
        config.addAppender(appender);
        LoggerConfig root = config.getRootLogger();
        root.addAppender(appender, null, null);
        root.setLevel(Log4j2Impl.SERVICE);
        context.updateLoggers();
    }

    @After
    public void tearDown() {
        LoggerContext context = (LoggerContext) LogManager.getContext(Log4j2Impl.class.getClassLoader(), false);
        context.getConfiguration().getRootLogger().removeAppender(APPENDER);
        context.updateLoggers();
    }

    @Test
    public void serviceLevel() {
        Log4j2Impl log = Log4j2Impl.getLoggerInstance("org.mmbase.test.service");
        assertTrue(log.isServiceEnabled());
        assertFalse(log.isDebugEnabled());
        assertTrue(log.isEnabledFor(Level.INFO));
        assertFalse(log.isEnabledFor(Level.TRACE));

        log.debug("not logged");
        log.service("service message");
        log.info("info message");
        log.fatal("fatal message", new RuntimeException("boom"));

        String out = writer.toString();
        assertFalse(out, out.contains("not logged"));
        assertTrue(out, out.contains("SERVICE org.mmbase.test.service service message"));
        assertTrue(out, out.contains("INFO org.mmbase.test.service info message"));
        assertTrue(out, out.contains("FATAL org.mmbase.test.service fatal message"));
        assertTrue(out, out.contains("boom"));
    }

    @Test
    public void setLevel() {
        Log4j2Impl log = Log4j2Impl.getLoggerInstance("org.mmbase.test.setlevel");
        assertFalse(log.isDebugEnabled());
        log.setLevel(Level.DEBUG);
        assertTrue(log.isDebugEnabled());
        assertFalse(log.isTraceEnabled());
        log.debug("debug message");
        assertTrue(writer.toString().contains("DEBUG org.mmbase.test.setlevel debug message"));
        log.setLevel(Level.WARN);
        assertFalse(log.isServiceEnabled());
        log.info("suppressed");
        assertFalse(writer.toString().contains("suppressed"));
    }

    @Test
    public void configureFromResource() {
        Log4j2Impl.doConfigure(ResourceLoader.getSystemRoot(), "org/mmbase/util/logging/log4j2/log4j2-test.xml");
        Log4j2Impl service = Log4j2Impl.getLoggerInstance("org.mmbase.test.configured.service");
        assertTrue(service.isServiceEnabled());
        assertFalse(service.isDebugEnabled());
        Log4j2Impl debug = Log4j2Impl.getLoggerInstance("org.mmbase.test.configured.debug");
        assertTrue(debug.isDebugEnabled());
        assertFalse(debug.isTraceEnabled());
        Log4j2Impl other = Log4j2Impl.getLoggerInstance("org.mmbase.test.configured.other");
        assertFalse(other.isEnabledFor(Level.INFO));
        assertTrue(other.isEnabledFor(Level.WARN));
    }

    @Test
    public void mdc() {
        org.mmbase.util.logging.MDC mdc = Log4j2Impl.getMDC();
        mdc.put("user", 42);
        assertEquals("42", mdc.get("user"));
        mdc.put("user", null);
        assertNull(mdc.get("user"));
    }
}
