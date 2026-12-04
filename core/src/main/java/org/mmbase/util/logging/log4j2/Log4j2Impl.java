/*
This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/

package org.mmbase.util.logging.log4j2;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.ThreadContext;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.ConfigurationFactory;
import org.apache.logging.log4j.core.config.ConfigurationSource;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.spi.ExtendedLogger;
import org.mmbase.core.event.EventManager;
import org.mmbase.core.event.SystemEvent;
import org.mmbase.core.event.SystemEventListener;
import org.mmbase.util.ResourceLoader;
import org.mmbase.util.ResourceWatcher;
import org.mmbase.util.logging.Level;
import org.mmbase.util.logging.Logger;
import org.mmbase.util.logging.Logging;
import org.mmbase.util.logging.MDC;

/**
 * MMBase {@link Logger} implementation that delegates to <a href="https://logging.apache.org/log4j/2.x/">Log4j 2</a>.
 *
 * Use it by putting this in <code>config/log/log.xml</code>:
 * <pre>
 * &lt;logging&gt;
 *   &lt;class&gt;org.mmbase.util.logging.log4j2.Log4j2Impl&lt;/class&gt;
 *   &lt;configuration&gt;log4j2.xml&lt;/configuration&gt;
 * &lt;/logging&gt;
 * </pre>
 * The configuration file is resolved with MMBase's {@link ResourceLoader}, so it can also be stored in the database,
 * and it is watched for changes. Any format Log4j 2 supports (xml, json, yaml, properties) can be used; the
 * format is recognized by the file's extension. If the configuration is empty, Log4j 2's own configuration
 * discovery is used (e.g. a <code>log4j2.xml</code> on the classpath).
 *
 * log4j-api and log4j-core must be available on the classpath.
 *
 * <table>
 * <caption>Level mapping</caption>
 * <tr><th>MMBase</th><th>Log4j 2</th></tr>
 * <tr><td>TRACE</td><td>TRACE (600)</td></tr>
 * <tr><td>DEBUG</td><td>DEBUG (500)</td></tr>
 * <tr><td>SERVICE</td><td>custom level SERVICE (450)</td></tr>
 * <tr><td>INFO</td><td>INFO (400)</td></tr>
 * <tr><td>WARN</td><td>WARN (300)</td></tr>
 * <tr><td>ERROR</td><td>ERROR (200)</td></tr>
 * <tr><td>FATAL</td><td>FATAL (100)</td></tr>
 * <tr><td>OFF</td><td>OFF (0)</td></tr>
 * </table>
 * So in a Log4j 2 configuration file you can use <code>level="service"</code>.
 *
 * The {@link MDC} is backed by Log4j 2's {@link ThreadContext}, which only stores Strings, so values are
 * stored as their string representation.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public final class Log4j2Impl implements Logger {

    /**
     * The extra level 'SERVICE', between INFO and DEBUG.
     */
    public static final org.apache.logging.log4j.Level SERVICE = org.apache.logging.log4j.Level.forName("SERVICE", 450);

    private static final String FQCN = Log4j2Impl.class.getName();

    private static Logger log = Logging.getLoggerInstance(Log4j2Impl.class);
    private static ResourceWatcher configWatcher;

    static {
        EventManager.getInstance().addEventListener(new SystemEventListener() {
                @Override
                public void notify(SystemEvent se) {
                    if (se instanceof SystemEvent.Shutdown) {
                        log.info("Shutting down log4j2");
                        shutdown();
                    }
                }
                @Override
                public int getWeight() {
                    // logging should be shut down last
                    return Integer.MAX_VALUE;
                }
            });
    }

    private final ExtendedLogger logger;

    private Log4j2Impl(ExtendedLogger logger) {
        this.logger = logger;
    }

    private static LoggerContext getContext() {
        return (LoggerContext) LogManager.getContext(Log4j2Impl.class.getClassLoader(), false);
    }

    public static Log4j2Impl getLoggerInstance(String name) {
        return new Log4j2Impl(getContext().getLogger(name));
    }

    public static MDC getMDC() {
        return new MDC() {
            @Override
            public void put(String key, Object value) {
                if (value != null) {
                    ThreadContext.put(key, String.valueOf(value));
                } else {
                    ThreadContext.remove(key);
                }
            }
            @Override
            public Object get(String key) {
                return ThreadContext.get(key);
            }
            @Override
            public String toString() {
                return "Log4j2 ThreadContext";
            }
        };
    }

    /**
     * Configures Log4j 2 with the given resource (relative to the logging configuration directory), and watches it for
     * changes.
     * @param s The configuration resource. If empty, log4j2 configures itself.
     */
    public static void configure(String s) {
        if (s == null || s.trim().isEmpty()) {
            log.info("Using default log4j2 configuration");
            return;
        }
        ResourceLoader rl = Logging.getResourceLoader();
        log.info("log4j2 configuration file: " + s + " -> " + rl.getResource(s));
        if (configWatcher != null) {
            configWatcher.exit();
        }
        configWatcher = new ResourceWatcher(rl) {
                @Override
                public void onChange(String resource) {
                    doConfigure(resourceLoader, resource);
                }
            };
        configWatcher.add(s);
        doConfigure(rl, s);
        configWatcher.start();
        log = getLoggerInstance(Log4j2Impl.class.getName());
    }

    static void doConfigure(ResourceLoader rl, String resource) {
        URL url = rl.getResource(resource);
        try (InputStream in = rl.getResourceAsStream(resource)) {
            if (in == null) {
                log.error("Could not find log4j2 configuration " + resource + " (" + url + ")");
                return;
            }
            LoggerContext context = getContext();
            ConfigurationSource source = new ConfigurationSource(in, url);
            Configuration configuration = ConfigurationFactory.getInstance().getConfiguration(context, source);
            if (configuration == null) {
                log.error("Could not parse log4j2 configuration " + url + " (unrecognized extension?)");
                return;
            }
            context.reconfigure(configuration);
        } catch (IOException ioe) {
            log.error("Could not read log4j2 configuration " + url + ": " + ioe.getMessage(), ioe);
        }
    }

    public static void shutdown() {
        if (configWatcher != null) {
            configWatcher.exit();
            configWatcher = null;
        }
        Configurator.shutdown(getContext());
    }

    static org.apache.logging.log4j.Level toLog4j2(Level l) {
        switch (l.toInt()) {
        case Level.TRACE_INT:   return org.apache.logging.log4j.Level.TRACE;
        case Level.DEBUG_INT:   return org.apache.logging.log4j.Level.DEBUG;
        case Level.SERVICE_INT: return SERVICE;
        case Level.INFO_INT:    return org.apache.logging.log4j.Level.INFO;
        case Level.WARN_INT:    return org.apache.logging.log4j.Level.WARN;
        case Level.ERROR_INT:   return org.apache.logging.log4j.Level.ERROR;
        case Level.FATAL_INT:   return org.apache.logging.log4j.Level.FATAL;
        case Level.OFF_INT:     return org.apache.logging.log4j.Level.OFF;
        default:                return org.apache.logging.log4j.Level.DEBUG;
        }
    }

    private void log(org.apache.logging.log4j.Level level, Object m, Throwable t) {
        logger.logIfEnabled(FQCN, level, null, m, t);
    }

    @Override
    public void trace(Object m)                { log(org.apache.logging.log4j.Level.TRACE, m, null); }
    @Override
    public void trace(Object m, Throwable t)   { log(org.apache.logging.log4j.Level.TRACE, m, t); }
    @Override
    public void debug(Object m)                { log(org.apache.logging.log4j.Level.DEBUG, m, null); }
    @Override
    public void debug(Object m, Throwable t)   { log(org.apache.logging.log4j.Level.DEBUG, m, t); }
    @Override
    public void service(Object m)              { log(SERVICE, m, null); }
    @Override
    public void service(Object m, Throwable t) { log(SERVICE, m, t); }
    @Override
    public void info(Object m)                 { log(org.apache.logging.log4j.Level.INFO, m, null); }
    @Override
    public void info(Object m, Throwable t)    { log(org.apache.logging.log4j.Level.INFO, m, t); }
    @Override
    public void warn(Object m)                 { log(org.apache.logging.log4j.Level.WARN, m, null); }
    @Override
    public void warn(Object m, Throwable t)    { log(org.apache.logging.log4j.Level.WARN, m, t); }
    @Override
    public void error(Object m)                { log(org.apache.logging.log4j.Level.ERROR, m, null); }
    @Override
    public void error(Object m, Throwable t)   { log(org.apache.logging.log4j.Level.ERROR, m, t); }
    @Override
    public void fatal(Object m)                { log(org.apache.logging.log4j.Level.FATAL, m, null); }
    @Override
    public void fatal(Object m, Throwable t)   { log(org.apache.logging.log4j.Level.FATAL, m, t); }

    @Override
    public boolean isTraceEnabled() {
        return logger.isTraceEnabled();
    }

    @Override
    public boolean isDebugEnabled() {
        return logger.isDebugEnabled();
    }

    @Override
    public boolean isServiceEnabled() {
        return logger.isEnabled(SERVICE);
    }

    @Override
    public boolean isEnabledFor(Level l) {
        return logger.isEnabled(toLog4j2(l));
    }

    @Override
    public void setLevel(Level p) {
        Configurator.setLevel(logger.getName(), toLog4j2(p));
    }

    @Override
    public String toString() {
        return "Log4j2Impl " + logger.getName();
    }
}
