/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.bridge.jsp.taglib.util;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.mmbase.cache.Cache;
import org.mmbase.util.logging.Logger;
import org.mmbase.util.logging.Logging;

/**
 * The cache for mm:cache: rendered pieces of JSP, by key. In memory this is an MMBase cache ('JspCache', configurable
 * in caches.xml), and optionally every entry is also stored as a file, so that it survives a restart.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.8
 */
public class JspCache extends Cache<String, JspCache.Entry> {

    private static final Logger log = Logging.getLoggerInstance(JspCache.class);

    private static final int FILE_VERSION = 1;

    /**
     * Expired entries are still used (served while one request renders the new version), also after a restart. Files
     * expired longer ago than this are removed.
     */
    private static final long KEEP_EXPIRED_MILLIS = 24L * 60 * 60 * 1000;
    private static final long SWEEP_INTERVAL_MILLIS = 60L * 60 * 1000;

    private static JspCache instance;

    public static synchronized JspCache getInstance() {
        if (instance == null) {
            instance = new JspCache(1000);
            instance.putCache();
        }
        return instance;
    }

    /**
     * A rendered piece of JSP, and until when it is valid.
     */
    public static class Entry implements Serializable {
        private static final long serialVersionUID = 1L;
        public final String content;
        public final long expires;

        public Entry(String content, long expires) {
            this.content = content;
            this.expires = expires;
        }

        public boolean isExpired(long now) {
            return now >= expires;
        }

        @Override
        public String toString() {
            return "expires " + new java.util.Date(expires) + " " + content.length() + " chars";
        }
    }

    /** Keys of which the expired entry is being rendered again, so that other requests serve the expired one meanwhile. */
    private final Map<String, Boolean> rendering = new ConcurrentHashMap<>();

    private volatile File directory;
    private final AtomicLong lastSweep = new AtomicLong(0);

    protected JspCache(int size) {
        super(size);
    }

    @Override
    public String getName() {
        return "JspCache";
    }

    @Override
    public String getDescription() {
        return "Pieces of JSP rendered by mm:cache, by key";
    }

    /**
     * The directory for the files, or <code>null</code> if there is none (then only memory is used).
     */
    protected File getDirectory() {
        if (directory == null) {
            try {
                File dataDir = org.mmbase.module.core.MMBase.getMMBase().getDataDir();
                if (dataDir == null) {
                    return null;
                }
                File dir = new File(dataDir, "jspcache");
                if (!dir.isDirectory() && !dir.mkdirs()) {
                    log.warn("Could not create " + dir + ", mm:cache entries are not stored on disk");
                    return null;
                }
                directory = dir;
            } catch (Exception e) {
                log.warn("No data directory: " + e.getMessage());
                return null;
            }
        }
        return directory;
    }

    /**
     * The entry for the key from memory, or else from disk (if persistent). Possibly expired, or <code>null</code>.
     */
    public Entry getEntry(String key, boolean persistent) {
        Entry entry = get(key);
        if (entry == null && persistent) {
            entry = read(key);
            if (entry != null) {
                put(key, entry);
            }
        }
        return entry;
    }

    public void putEntry(String key, Entry entry, boolean persistent) {
        put(key, entry);
        if (persistent) {
            write(key, entry);
            sweep(System.currentTimeMillis());
        }
    }

    /**
     * Claims rendering the expired entry for the key. Only one request does that; the others get <code>false</code> and
     * serve the expired one.
     */
    public boolean claim(String key) {
        return rendering.putIfAbsent(key, Boolean.TRUE) == null;
    }

    public void release(String key) {
        rendering.remove(key);
    }

    @Override
    public void clear() {
        super.clear();
        File dir = getDirectory();
        if (dir != null) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.getName().endsWith(".entry")) {
                        f.delete();
                    }
                }
            }
        }
    }

    static String fileName(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder buf = new StringBuilder();
            for (byte b : digest) {
                buf.append(String.format("%02x", b));
            }
            return buf.append(".entry").toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    protected Entry read(String key) {
        File dir = getDirectory();
        if (dir == null) {
            return null;
        }
        File file = new File(dir, fileName(key));
        if (!file.isFile()) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != FILE_VERSION) {
                return null;
            }
            long expires = in.readLong();
            String storedKey = in.readUTF();
            if (!key.equals(storedKey)) {
                return null;
            }
            byte[] content = new byte[in.readInt()];
            in.readFully(content);
            return new Entry(new String(content, StandardCharsets.UTF_8), expires);
        } catch (IOException ioe) {
            log.warn("Could not read " + file + ": " + ioe.getMessage());
            return null;
        }
    }

    protected void write(String key, Entry entry) {
        File dir = getDirectory();
        if (dir == null) {
            return;
        }
        File file = new File(dir, fileName(key));
        try {
            File tmp = File.createTempFile("jspcache", ".tmp", dir);
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
                out.writeInt(FILE_VERSION);
                out.writeLong(entry.expires);
                out.writeUTF(key);
                byte[] content = entry.content.getBytes(StandardCharsets.UTF_8);
                out.writeInt(content.length);
                out.write(content);
            }
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException amnse) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ioe) {
            log.warn("Could not write " + file + ": " + ioe.getMessage());
        }
    }

    /**
     * At most once an hour, removes files that expired longer than a day ago (and left over temporary files).
     */
    protected void sweep(final long now) {
        long last = lastSweep.get();
        if (now - last < SWEEP_INTERVAL_MILLIS || !lastSweep.compareAndSet(last, now)) {
            return;
        }
        final File dir = getDirectory();
        if (dir == null) {
            return;
        }
        org.mmbase.util.ThreadPools.jobsExecutor.execute(new Runnable() {
            @Override
            public void run() {
                File[] files = dir.listFiles();
                if (files == null) {
                    return;
                }
                int removed = 0;
                for (File f : files) {
                    String name = f.getName();
                    if (name.endsWith(".tmp") && now - f.lastModified() > SWEEP_INTERVAL_MILLIS) {
                        if (f.delete()) {
                            removed++;
                        }
                    } else if (name.endsWith(".entry")) {
                        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
                            in.readInt();
                            long expires = in.readLong();
                            if (now - expires > KEEP_EXPIRED_MILLIS && f.delete()) {
                                removed++;
                            }
                        } catch (IOException ioe) {
                            f.delete();
                        }
                    }
                }
                log.service("Removed " + removed + " expired mm:cache files from " + dir);
            }
        });
    }
}
