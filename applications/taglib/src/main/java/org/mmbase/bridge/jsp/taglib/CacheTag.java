/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.bridge.jsp.taglib;

import java.io.IOException;

import javax.servlet.jsp.JspTagException;

import org.mmbase.bridge.jsp.taglib.util.Attribute;
import org.mmbase.bridge.jsp.taglib.util.JspCache;
import org.mmbase.util.logging.Logger;
import org.mmbase.util.logging.Logging;

/**
 * Caches the rendered body by key, for <code>time</code> seconds. When an entry has expired, one request renders the
 * body again, and other requests meanwhile get the expired entry. Entries are also stored on disk (unless
 * <code>persistent="false"</code>), so they survive a restart. See {@link JspCache}.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.8
 */
public class CacheTag extends ContextReferrerTag {

    private static final Logger log = Logging.getLoggerInstance(CacheTag.class);

    private Attribute key        = Attribute.NULL;
    private Attribute time       = Attribute.NULL;
    private Attribute persistent = Attribute.NULL;

    private String  usedKey;
    private boolean claimed;
    private JspCache.Entry stale;

    public void setKey(String k) throws JspTagException {
        key = getAttribute(k);
    }

    public void setTime(String t) throws JspTagException {
        time = getAttribute(t);
    }

    public void setPersistent(String p) throws JspTagException {
        persistent = getAttribute(p);
    }

    @Override
    public int doStartTag() throws JspTagException {
        usedKey = key.getString(this);
        if (usedKey.length() == 0) {
            throw new JspTagException("mm:cache needs a key");
        }
        claimed = false;
        stale = null;
        JspCache cache = JspCache.getInstance();
        if (! cache.isActive()) {
            usedKey = null;
            return EVAL_BODY_BUFFERED;
        }
        long now = System.currentTimeMillis();
        JspCache.Entry entry = cache.getEntry(usedKey, persistent.getBoolean(this, true));
        if (entry != null) {
            if (! entry.isExpired(now)) {
                write(entry.content);
                return SKIP_BODY;
            }
            if (cache.claim(usedKey)) {
                claimed = true;
                stale = entry;
                log.debug("Rendering expired " + usedKey);
                return EVAL_BODY_BUFFERED;
            }
            // someone else is rendering it already
            write(entry.content);
            return SKIP_BODY;
        }
        return EVAL_BODY_BUFFERED;
    }

    @Override
    public int doAfterBody() throws JspTagException {
        return SKIP_BODY;
    }

    @Override
    public int doEndTag() throws JspTagException {
        if (bodyContent != null) {
            String content = bodyContent.getString();
            if (usedKey != null) {
                long expires = System.currentTimeMillis() + time.getLong(this, 3600) * 1000;
                JspCache.getInstance().putEntry(usedKey, new JspCache.Entry(content, expires), persistent.getBoolean(this, true));
            }
            try {
                bodyContent.clearBody();
                bodyContent.getEnclosingWriter().write(content);
            } catch (IOException ioe) {
                throw new TaglibException(ioe);
            }
        }
        return super.doEndTag();
    }

    /**
     * If rendering the body of an expired entry fails, the expired entry is used once more.
     */
    @Override
    public void doCatch(Throwable e) throws Throwable {
        if (stale != null) {
            log.warn("Using expired " + usedKey + " because rendering failed: " + e.getMessage(), e);
            write(stale.content);
        } else {
            throw e;
        }
    }

    @Override
    public void doFinally() {
        if (claimed) {
            JspCache.getInstance().release(usedKey);
        }
        claimed = false;
        stale = null;
        usedKey = null;
        bodyContent = null;
        super.doFinally();
    }

    private void write(String content) throws JspTagException {
        try {
            pageContext.getOut().write(content);
        } catch (IOException ioe) {
            throw new TaglibException(ioe);
        }
    }
}
