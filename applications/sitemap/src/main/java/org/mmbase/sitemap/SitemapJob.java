/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import org.mmbase.util.logging.Logger;
import org.mmbase.util.logging.Logging;

/**
 * Generates the sitemap. To schedule it, e.g. every night at 3:00, add to config/utils/crontab.xml:
 * <pre>
 * &lt;property name="sitemap"&gt;0 3 * * *|org.mmbase.sitemap.SitemapJob||&lt;/property&gt;
 * </pre>
 * and make the ttl in the sitemap configuration long enough (e.g. a few days) to not also
 * trigger generation by requests.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public class SitemapJob implements Runnable {

    private static final Logger log = Logging.getLoggerInstance(SitemapJob.class);

    @Override
    public void run() {
        try {
            SitemapGenerator.getInstance().generate();
        } catch (Exception e) {
            log.error("Could not generate sitemap: " + e.getMessage(), e);
        }
    }
}
