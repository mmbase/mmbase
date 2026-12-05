/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.bridge.jsp.taglib.util;

import java.io.Serializable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.mmbase.cache.Cache;

/**
 * The cache for mm:cache: rendered pieces of JSP, by key. This is an MMBase cache ('JspCache', configurable in
 * caches.xml), so in memory only.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.8
 */
public class JspCache extends Cache<String, JspCache.Entry> {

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
     * Claims rendering the expired entry for the key. Only one request does that; the others get <code>false</code> and
     * serve the expired one.
     */
    public boolean claim(String key) {
        return rendering.putIfAbsent(key, Boolean.TRUE) == null;
    }

    public void release(String key) {
        rendering.remove(key);
    }
}
