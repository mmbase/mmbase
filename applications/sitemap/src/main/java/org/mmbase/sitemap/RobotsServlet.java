/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import javax.servlet.ServletException;
import javax.servlet.http.*;

import org.mmbase.util.logging.Logger;
import org.mmbase.util.logging.Logging;

/**
 * Serves robots.txt, with a line referring to the sitemap, and disallowing urls of nodes, as
 * configured in the &lt;robots&gt; element of the sitemap configuration (see {@link SitemapConfig}).
 * Map it in web.xml, instead of a static robots.txt:
 * <pre>
 * &lt;servlet&gt;
 *   &lt;servlet-name&gt;robots&lt;/servlet-name&gt;
 *   &lt;servlet-class&gt;org.mmbase.sitemap.RobotsServlet&lt;/servlet-class&gt;
 * &lt;/servlet&gt;
 * &lt;servlet-mapping&gt;
 *   &lt;servlet-name&gt;robots&lt;/servlet-name&gt;
 *   &lt;url-pattern&gt;/robots.txt&lt;/url-pattern&gt;
 * &lt;/servlet-mapping&gt;
 * </pre>
 * The init-param <code>config</code> is the same as for {@link SitemapServlet}.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public class RobotsServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private static final Logger log = Logging.getLoggerInstance(RobotsServlet.class);

    private transient SitemapGenerator generator;
    private volatile String lastGood;

    @Override
    public void init() throws ServletException {
        String config = getInitParameter("config");
        generator = SitemapGenerator.getInstance(config == null || config.trim().isEmpty() ? SitemapGenerator.DEFAULT_CONFIG : config.trim());
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        generator.setRequestBaseUrl(SitemapContext.requestBase(request));
        String robots;
        try {
            robots = generator.robots();
            lastGood = robots;
        } catch (Exception e) {
            // never block crawlers by accident: serve the previous version, or an empty robots.txt
            log.error("Could not make robots.txt: " + e.getMessage(), e);
            robots = lastGood == null ? "" : lastGood;
        }
        byte[] bytes = robots.getBytes(StandardCharsets.UTF_8);
        response.setContentType("text/plain;charset=UTF-8");
        response.setHeader("Cache-Control", "public, max-age=3600");
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
    }
}
