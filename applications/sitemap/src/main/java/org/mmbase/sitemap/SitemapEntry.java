/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import java.util.*;

/**
 * One &lt;url&gt; of a sitemap.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public class SitemapEntry {

    private final String loc;
    private final Date lastModified;
    private final String changefreq;
    private final String priority;
    private final Map<String, String> alternates;

    /**
     * @param loc absolute url
     * @param lastModified may be <code>null</code>
     * @param changefreq may be <code>null</code>, otherwise one of always, hourly, daily, weekly, monthly, yearly, never
     * @param priority may be <code>null</code>, otherwise 0.0 - 1.0
     * @param alternates hreflang to absolute url, may be <code>null</code>
     */
    public SitemapEntry(String loc, Date lastModified, String changefreq, String priority, Map<String, String> alternates) {
        if (loc == null) {
            throw new IllegalArgumentException("loc is required");
        }
        this.loc = loc;
        this.lastModified = lastModified == null || lastModified.getTime() <= 0 ? null : lastModified;
        this.changefreq = changefreq;
        this.priority = priority;
        this.alternates = alternates == null || alternates.isEmpty() ? Collections.<String, String>emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(alternates));
    }

    public SitemapEntry(String loc) {
        this(loc, null, null, null, null);
    }

    public String getLoc() {
        return loc;
    }
    public Date getLastModified() {
        return lastModified;
    }
    public String getChangefreq() {
        return changefreq;
    }
    public String getPriority() {
        return priority;
    }
    public Map<String, String> getAlternates() {
        return alternates;
    }

    @Override
    public String toString() {
        return loc;
    }
}
