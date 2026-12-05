/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.mmbase.bridge.ContextProvider;
import org.mmbase.module.core.MMBase;
import org.mmbase.util.ResourceLoader;
import org.mmbase.util.logging.Logger;
import org.mmbase.util.logging.Logging;
import org.mmbase.util.xml.EntityResolver;

/**
 * Generates the sitemap files, and keeps track of the current ones. Generation does not need an
 * actual request (urls are made on behalf of a {@link SitemapRequest}), so it can happen in the
 * background, or be scheduled with {@link SitemapJob}.
 * <p>
 * Every generation is written to a new directory, which replaces the previous one only when it is
 * complete. The current one is found again after a restart.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public class SitemapGenerator {

    private static final Logger log = Logging.getLoggerInstance(SitemapGenerator.class);


    static {
        EntityResolver.registerSystemID("http://www.mmbase.org/xmlns/sitemap", "sitemap.xsd", SitemapGenerator.class);
    }


    public static final String DEFAULT_CONFIG = "utils/sitemap.xml";

    private static final Map<String, SitemapGenerator> INSTANCES = new ConcurrentHashMap<>();

    private static final ExecutorService BACKGROUND = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sitemap generator");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private final String configName;
    private final Object lock = new Object();
    private final AtomicBoolean scheduled = new AtomicBoolean(false);
    private volatile SitemapWriter.Result current;
    private volatile boolean restored;
    private volatile long ttl = -1;
    private volatile String configuration;
    private volatile String robots;
    private volatile long robotsExpires;
    private volatile String requestBaseUrl;

    public static SitemapGenerator getInstance() {
        return getInstance(DEFAULT_CONFIG);
    }

    public static SitemapGenerator getInstance(String configName) {
        return INSTANCES.computeIfAbsent(configName, SitemapGenerator::new);
    }

    protected SitemapGenerator(String configName) {
        this.configName = configName;
    }

    /**
     * The scheme and host as seen in a request, used if the configuration does not specify a base url.
     */
    public void setRequestBaseUrl(String baseUrl) {
        if (this.requestBaseUrl == null) {
            this.requestBaseUrl = baseUrl;
        }
    }

    public SitemapConfig readConfig() throws Exception {
        SitemapConfig config = new SitemapConfig(ResourceLoader.getConfigurationRoot().getDocument(configName, false, SitemapGenerator.class));
        ttl = config.ttl;
        configuration = fingerprint(configName);
        return config;
    }

    /**
     * A fingerprint (SHA-256) of the configuration file, or <code>null</code> if it cannot be read.
     */
    static String fingerprint(String configName) {
        try (InputStream in = ResourceLoader.getConfigurationRoot().getResourceAsStream(configName)) {
            if (in == null) {
                return null;
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                digest.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            log.warn("Could not read " + configName + ": " + e.getMessage());
            return null;
        }
    }

    /**
     * The current sitemap, or <code>null</code> if there is none yet.
     */
    public SitemapWriter.Result getCurrent() {
        if (!restored) {
            synchronized (lock) {
                if (!restored) {
                    try {
                        SitemapConfig config = readConfig();
                        File dir = directory(config);
                        File[] generations = dir.listFiles(f -> f.isDirectory() && f.getName().matches("\\d{1,18}"));
                        if (generations != null && generations.length > 0) {
                            Arrays.sort(generations, Comparator.comparing((File f) -> Long.parseLong(f.getName())).reversed());
                            current = SitemapWriter.Result.read(generations[0]);
                            if (current != null) {
                                log.info("Found sitemap of " + new Date(current.generated) + " with " + current.getCount() + " urls in " + generations[0]);
                            }
                        }
                    } catch (Exception e) {
                        log.warn("Could not look for a previous sitemap: " + e.getMessage());
                    }
                    restored = true;
                }
            }
        }
        return current;
    }

    /**
     * Whether the current sitemap is older than the configured ttl, was generated with another configuration (e.g. a
     * different base url), or there is none.
     */
    public boolean isExpired() {
        SitemapWriter.Result r = getCurrent();
        if (r == null) {
            return true;
        }
        if (configuration != null && !configuration.equals(r.configuration)) {
            log.debug("The configuration " + configName + " changed since " + new Date(r.generated) + ", regenerating the sitemap");
            return true;
        }
        return ttl >= 0 && System.currentTimeMillis() > r.generated + ttl;
    }

    /**
     * Generates the sitemap on a background thread with low priority, unless that is happening already.
     */
    public void generateInBackground() {
        if (scheduled.compareAndSet(false, true)) {
            BACKGROUND.execute(() -> {
                try {
                    generate();
                } catch (Exception e) {
                    log.error("Could not generate sitemap: " + e.getMessage(), e);
                } finally {
                    scheduled.set(false);
                }
            });
        }
    }

    /**
     * Generates the sitemap now, in the current thread, and makes it the current one.
     */
    public SitemapWriter.Result generate() throws Exception {
        // find the previous one first, so that requests meanwhile don't wait for this generation
        getCurrent();
        synchronized (lock) {
            long start = System.currentTimeMillis();
            SitemapConfig config = readConfig();
            String baseUrl = baseUrl(config);
            File dir = directory(config);
            File tmp = new File(dir, start + ".tmp");
            if (!tmp.mkdirs()) {
                throw new IOException("Could not create " + tmp);
            }
            SitemapContext context = context(config, baseUrl);
            SitemapWriter.Result result;
            try (SitemapWriter writer = new SitemapWriter(tmp, config.maxUrls, config.maxBytes, start)) {
                writer.setConfiguration(configuration);
                Set<String> seen = new HashSet<>();
                Consumer<SitemapEntry> out = entry -> {
                    if (seen.add(entry.getLoc())) {
                        try {
                            writer.write(entry);
                        } catch (IOException ioe) {
                            throw new RuntimeException(ioe);
                        }
                    }
                };
                for (SitemapEntries source : config.sources) {
                    if (source == SitemapConfig.BREAK) {
                        writer.newFile();
                        continue;
                    }
                    int before = writer.getCount();
                    source.generate(context, out);
                    log.debug(source + ": " + (writer.getCount() - before) + " urls");
                }
                result = writer.finish(context.absolute(context.getRequest().getRequestURI()));
            } catch (Exception e) {
                delete(tmp);
                throw e;
            }
            File target = new File(dir, String.valueOf(start));
            if (!tmp.renameTo(target)) {
                delete(tmp);
                throw new IOException("Could not rename " + tmp + " to " + target);
            }
            result = SitemapWriter.Result.read(target);
            SitemapWriter.Result previous = current;
            current = result;
            restored = true;
            cleanup(dir, previous == null ? null : previous.directory, target);
            log.info("Generated sitemap with " + result.getCount() + " urls in " + result.files.size() + " file(s) in " + (System.currentTimeMillis() - start) + " ms");
            return result;
        }
    }

    /**
     * The contents of robots.txt, see {@link SitemapConfig}. It is cached for the configured ttl.
     */
    public String robots() throws Exception {
        String r = robots;
        if (r != null && System.currentTimeMillis() < robotsExpires) {
            return r;
        }
        SitemapConfig config = readConfig();
        String baseUrl = baseUrl(config);
        Set<String> paths = new LinkedHashSet<>();
        if (!config.robotsDisallow.isEmpty()) {
            SitemapContext context = context(config, baseUrl);
            Consumer<SitemapEntry> out = entry -> {
                paths.add(path(baseUrl, entry.getLoc()));
                for (String alternate : entry.getAlternates().values()) {
                    paths.add(path(baseUrl, alternate));
                }
            };
            for (SitemapEntries source : config.robotsDisallow) {
                source.generate(context, out);
            }
            paths.remove(null);
        }
        robots = robots(config.robotsText, paths, config.robotsSitemap ? context(config, baseUrl).path(config.path) : null);
        robotsExpires = System.currentTimeMillis() + Math.max(0, config.ttl);
        return robots;
    }

    /**
     * Assembles robots.txt.
     * @param text copied as is, may be <code>null</code>
     * @param disallow paths to disallow for all user agents (exactly, not as prefix)
     * @param sitemap absolute url of the sitemap, or <code>null</code>
     */
    static String robots(String text, Collection<String> disallow, String sitemap) {
        StringBuilder b = new StringBuilder();
        if (text != null && !text.isEmpty()) {
            b.append(text).append('\n');
        }
        if (!disallow.isEmpty()) {
            if (b.length() > 0) {
                b.append('\n');
            }
            b.append("User-agent: *\n");
            for (String p : disallow) {
                b.append("Disallow: ").append(p).append("$\n");
            }
        }
        if (sitemap != null) {
            if (b.length() > 0) {
                b.append('\n');
            }
            b.append("Sitemap: ").append(sitemap).append('\n');
        }
        return b.toString();
    }

    /**
     * The path (and query) of an absolute url, if it is on the given base url, otherwise <code>null</code>.
     * robots.txt can only contain paths.
     */
    static String path(String baseUrl, String url) {
        if (!url.startsWith(baseUrl)) {
            return null;
        }
        String p = url.substring(baseUrl.length());
        if (!p.startsWith("/")) {
            return null;
        }
        // * and $ have a special meaning in robots.txt
        return p.replace("*", "%2A").replace("$", "%24");
    }

    private String baseUrl(SitemapConfig config) {
        String baseUrl = config.baseUrl != null ? config.baseUrl : requestBaseUrl;
        if (baseUrl == null) {
            throw new IllegalStateException("No base url known. Configure it with the 'baseurl' attribute in " + configName);
        }
        return baseUrl;
    }

    private SitemapContext context(SitemapConfig config, String baseUrl) {
        return new SitemapContext(new SitemapRequest(baseUrl, config.path), null,
                                  ContextProvider.getDefaultCloudContext().getCloud("mmbase"), config, baseUrl);
    }

    File directory(SitemapConfig config) {
        File dir = config.directory != null ? new File(config.directory) : new File(MMBase.getMMBase().getDataDir(), "sitemap");
        dir.mkdirs();
        return dir;
    }

    /**
     * Removes old generations, except the current and the previous one (which may still be served
     * to someone).
     */
    private static void cleanup(File dir, File previous, File current) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (f.isDirectory() && !f.equals(current) && !f.equals(previous)) {
                delete(f);
            }
        }
    }

    private static void delete(File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) {
                delete(c);
            }
        }
        if (!f.delete()) {
            log.warn("Could not delete " + f);
        }
    }
}
