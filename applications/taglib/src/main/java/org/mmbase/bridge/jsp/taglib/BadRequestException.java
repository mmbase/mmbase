/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.bridge.jsp.taglib;

import javax.servlet.jsp.JspTagException;

/**
 * Thrown when a value from the request is not valid, e.g. by mm:import with a 'pattern' that the value does not match,
 * if it is too late to respond 400 (the response is committed already). Map it in web.xml to an error page:
 * <pre>
 *  &lt;error-page&gt;
 *    &lt;exception-type&gt;org.mmbase.bridge.jsp.taglib.BadRequestException&lt;/exception-type&gt;
 *    &lt;location&gt;/errorpages/400.jsp&lt;/location&gt;
 *  &lt;/error-page&gt;
 * </pre>
 * Otherwise it is just an exception, and the generic error page (typically 500) handles it.
 *
 * @since MMBase-1.9.8
 */
public class BadRequestException extends JspTagException {

    private static final long serialVersionUID = 1L;

    public BadRequestException(String message) {
        super(message);
    }
}
