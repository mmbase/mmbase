/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

import org.mmbase.util.logging.Logger;
import org.mmbase.util.logging.Logging;

/**
 * Streams {@link SitemapEntry}s to sitemap files in a directory. A new file is started when the
 * current one would get more than the maximum number of urls or bytes, or when {@link #newFile}
 * is called. If that results in more than one file, a sitemap index referring to them is written
 * too. Every file gets as last modification time the newest &lt;lastmod&gt; of its entries, which is
 * also its &lt;lastmod&gt; in the index, so that search engines only need to fetch what changed.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public class SitemapWriter implements Closeable {

    private static final Logger log = Logging.getLoggerInstance(SitemapWriter.class);

    static final String NS = "http://www.sitemaps.org/schemas/sitemap/0.9";
    static final String XHTML_NS = "http://www.w3.org/1999/xhtml";

    static final String INDEX = "index.xml";
    static final String INFO = "info.properties";

    private static final byte[] HEADER = ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                                          "<urlset xmlns=\"" + NS + "\" xmlns:xhtml=\"" + XHTML_NS + "\">\n").getBytes(StandardCharsets.UTF_8);
    private static final byte[] FOOTER = "</urlset>\n".getBytes(StandardCharsets.UTF_8);

    private final File directory;
    private final int maxUrls;
    private final long maxBytes;
    private final long generated;

    private final List<FileInfo> files = new ArrayList<>();
    private OutputStream out;
    private int urls;
    private long bytes;
    private long lastModified;
    private int total;
    private String configuration;

    /** A written sitemap file. */
    public static class FileInfo {
        public final String name;
        public final int count;
        public final long lastModified;
        FileInfo(String name, int count, long lastModified) {
            this.name = name;
            this.count = count;
            this.lastModified = lastModified;
        }
    }

    /**
     * @param generated the time of generation, used as last modification time of files without any &lt;lastmod&gt;
     */
    public SitemapWriter(File directory, int maxUrls, long maxBytes, long generated) {
        this.directory = directory;
        this.maxUrls = maxUrls;
        this.maxBytes = maxBytes;
        this.generated = generated;
    }

    /**
     * A fingerprint of the configuration this sitemap is generated with. It is stored with the result, so that a
     * changed configuration can be recognized (see {@link Result#configuration}).
     */
    public void setConfiguration(String configuration) {
        this.configuration = configuration;
    }

    public void write(SitemapEntry entry) throws IOException {
        byte[] url = url(entry).getBytes(StandardCharsets.UTF_8);
        if (out != null && urls > 0 && (urls >= maxUrls || bytes + url.length + FOOTER.length > maxBytes)) {
            closeFile();
        }
        if (out == null) {
            openFile();
        }
        out.write(url);
        bytes += url.length;
        urls++;
        total++;
        if (entry.getLastModified() != null) {
            lastModified = Math.max(lastModified, entry.getLastModified().getTime());
        }
    }

    /**
     * The next entry will start a new file (unless the current one is still empty).
     */
    public void newFile() throws IOException {
        if (out != null && urls > 0) {
            closeFile();
        }
    }

    public int getCount() {
        return total;
    }

    /**
     * Finishes the last file, and writes the index if there is more than one file, and the info
     * file which {@link Result#read} uses.
     * @param fileUrl absolute url of the sitemap; files of a split sitemap are this url with <code>?page=n</code>
     */
    public Result finish(String fileUrl) throws IOException {
        if (out == null && files.isEmpty()) {
            openFile();
        }
        if (out != null) {
            closeFile();
        }
        if (files.size() > 1) {
            try (Writer w = new OutputStreamWriter(new FileOutputStream(new File(directory, INDEX)), StandardCharsets.UTF_8)) {
                w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
                w.write("<sitemapindex xmlns=\"" + NS + "\">\n");
                for (int i = 0; i < files.size(); i++) {
                    w.write("  <sitemap><loc>" + escape(fileUrl + "?page=" + (i + 1)) + "</loc>");
                    w.write("<lastmod>" + w3c(new Date(files.get(i).lastModified)) + "</lastmod></sitemap>\n");
                }
                w.write("</sitemapindex>\n");
            }
            touch(new File(directory, INDEX), newest(files));
        }
        Properties info = new Properties();
        info.setProperty("generated", String.valueOf(generated));
        info.setProperty("files", String.valueOf(files.size()));
        if (configuration != null) {
            info.setProperty("configuration", configuration);
        }
        for (int i = 0; i < files.size(); i++) {
            info.setProperty("file." + (i + 1) + ".count", String.valueOf(files.get(i).count));
            info.setProperty("file." + (i + 1) + ".lastmodified", String.valueOf(files.get(i).lastModified));
        }
        try (OutputStream o = new FileOutputStream(new File(directory, INFO))) {
            info.store(o, "sitemap");
        }
        return new Result(directory, files, generated, configuration);
    }

    @Override
    public void close() throws IOException {
        if (out != null) {
            out.close();
            out = null;
        }
    }

    private void openFile() throws IOException {
        out = new BufferedOutputStream(new FileOutputStream(new File(directory, fileName(files.size() + 1))));
        out.write(HEADER);
        bytes = HEADER.length;
        urls = 0;
        lastModified = 0;
    }

    private void closeFile() throws IOException {
        out.write(FOOTER);
        out.close();
        out = null;
        long lm = lastModified > 0 ? lastModified : generated;
        String name = fileName(files.size() + 1);
        touch(new File(directory, name), lm);
        files.add(new FileInfo(name, urls, lm));
    }

    /**
     * Sets the last modification time of the file, for whoever looks at it. What is served relies
     * on {@link Result#lastModified} though, so failure is only logged.
     */
    private static void touch(File file, long time) {
        if (!file.setLastModified(time)) {
            log.warn("Could not set last modification time of " + file);
        }
    }

    static String fileName(int i) {
        return "sitemap-" + i + ".xml";
    }

    static long newest(List<FileInfo> files) {
        long result = 0;
        for (FileInfo f : files) {
            result = Math.max(result, f.lastModified);
        }
        return result;
    }

    static String url(SitemapEntry e) {
        StringBuilder b = new StringBuilder();
        b.append("  <url><loc>").append(escape(e.getLoc())).append("</loc>");
        if (e.getLastModified() != null) {
            b.append("<lastmod>").append(w3c(e.getLastModified())).append("</lastmod>");
        }
        if (e.getChangefreq() != null) {
            b.append("<changefreq>").append(escape(e.getChangefreq())).append("</changefreq>");
        }
        if (e.getPriority() != null) {
            b.append("<priority>").append(escape(e.getPriority())).append("</priority>");
        }
        for (Map.Entry<String, String> a : e.getAlternates().entrySet()) {
            b.append("\n    <xhtml:link rel=\"alternate\" hreflang=\"").append(escape(a.getKey()))
                .append("\" href=\"").append(escape(a.getValue())).append("\"/>");
        }
        b.append("</url>\n");
        return b.toString();
    }

    static String w3c(Date date) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX");
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(date);
    }

    static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
            case '&': b.append("&amp;"); break;
            case '<': b.append("&lt;"); break;
            case '>': b.append("&gt;"); break;
            case '"': b.append("&quot;"); break;
            case '\'': b.append("&apos;"); break;
            default: b.append(c);
            }
        }
        return b.toString();
    }

    /** A generated sitemap on disk. */
    public static class Result {
        public final File directory;
        public final List<FileInfo> files;
        public final long generated;
        /**
         * The fingerprint of the configuration it was generated with, or <code>null</code> if unknown (e.g. generated by
         * an older version).
         */
        public final String configuration;

        Result(File directory, List<FileInfo> files, long generated, String configuration) {
            this.directory = directory;
            this.files = Collections.unmodifiableList(new ArrayList<>(files));
            this.generated = generated;
            this.configuration = configuration;
        }

        public int getCount() {
            int count = 0;
            for (FileInfo f : files) {
                count += f.count;
            }
            return count;
        }

        /**
         * @param page 0 for the sitemap itself (the index if there are several files), 1..n for the files
         * @return the file, or <code>null</code> if there is no such page
         */
        public File get(int page) {
            if (page == 0) {
                return new File(directory, files.size() > 1 ? INDEX : files.get(0).name);
            }
            if (files.size() < 2 || page < 1 || page > files.size()) {
                return null;
            }
            return new File(directory, files.get(page - 1).name);
        }

        /**
         * The last modification time of what {@link #get} returns for the same page: the newest
         * &lt;lastmod&gt; of its entries (the generation time if none), or -1 if there is no such page.
         */
        public long lastModified(int page) {
            if (page == 0) {
                return files.size() > 1 ? newest(files) : files.get(0).lastModified;
            }
            if (files.size() < 2 || page < 1 || page > files.size()) {
                return -1;
            }
            return files.get(page - 1).lastModified;
        }

        /**
         * Reads back a result written by {@link SitemapWriter#finish}, or <code>null</code> if the directory does not contain one.
         */
        public static Result read(File directory) {
            File infoFile = new File(directory, INFO);
            if (!infoFile.isFile()) {
                return null;
            }
            Properties info = new Properties();
            try (InputStream in = new FileInputStream(infoFile)) {
                info.load(in);
                int n = Integer.parseInt(info.getProperty("files"));
                List<FileInfo> files = new ArrayList<>();
                for (int i = 1; i <= n; i++) {
                    files.add(new FileInfo(fileName(i),
                                           Integer.parseInt(info.getProperty("file." + i + ".count")),
                                           Long.parseLong(info.getProperty("file." + i + ".lastmodified"))));
                }
                return new Result(directory, files, Long.parseLong(info.getProperty("generated")), info.getProperty("configuration"));
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }
    }
}
