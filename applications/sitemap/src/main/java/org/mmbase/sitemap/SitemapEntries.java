/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import java.util.Map;
import java.util.function.Consumer;

/**
 * A source of sitemap entries. Besides the built in ones (&lt;url&gt; and &lt;nodes&gt; in the
 * configuration), an implementation can be configured with
 * <pre>
 * &lt;entries class="com.example.MyEntries"&gt;
 *   &lt;param name="foo"&gt;bar&lt;/param&gt;
 * &lt;/entries&gt;
 * </pre>
 * It needs a public constructor without arguments. Entries with a url that was already produced
 * (by this or an earlier source) are ignored.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public interface SitemapEntries {

    /**
     * Called once, after construction, with the &lt;param&gt;s of the configuration.
     */
    default void init(Map<String, String> params) {
    }

    /**
     * Produces the entries. {@link SitemapContext#entries} helps with the urls of nodes, and with the
     * alternates for every configured language.
     */
    void generate(SitemapContext context, Consumer<SitemapEntry> out) throws Exception;
}
