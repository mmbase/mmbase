/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.bridge.jsp.taglib;
import org.mmbase.bridge.jsp.taglib.util.*;
import javax.servlet.jsp.JspException;
import javax.servlet.jsp.JspTagException;
import javax.servlet.jsp.SkipPageException;
import javax.servlet.jsp.PageContext;
import javax.servlet.http.*;

import org.mmbase.datatypes.DataType;
import org.mmbase.datatypes.DataTypeCollector;
import org.mmbase.datatypes.DataTypes;
import org.mmbase.util.LocalizedString;
import org.mmbase.util.transformers.CharTransformer;
import org.mmbase.util.logging.Logger;
import org.mmbase.util.logging.Logging;

import java.util.*;

/**
 * The importtag puts things in the context. It can find them from the
 * environment or from its body.
 *
 * @author Michiel Meeuwissen
 * @see    ContextTag
 * @version $Id$
 */

public class ImportTag extends ContextReferrerTag {
    private static final Logger log = Logging.getLoggerInstance(ImportTag.class);

    protected Attribute required = Attribute.NULL;
    protected Attribute from     = Attribute.NULL;

    protected Attribute externid = Attribute.NULL;
    private   Attribute reset    = Attribute.NULL;
    private   Attribute pattern  = Attribute.NULL;
    private   Attribute datatype = Attribute.NULL;

    private   boolean found = false;
    private   String  useId = null;
    private   Object value = null;
    private   boolean emptyValue = false;

    /**
     * The extern id it the identifier in some external source.
     */

    public void setExternid(String e) throws JspTagException {
        externid = getAttribute(e);
    }

    /**
     * If 'required' then the variable must be available in the
     * external source, otherwise exception.
     *
     */
    public void setRequired(String b) throws JspTagException {
        required = getAttribute(b);
    }


    /**
     * If 'required' then the variable must be available in the
     * external source, otherwise exception.
     *
     */
    public void setReset(String b) throws JspTagException {
        reset = getAttribute(b);
    }

    /**
     * A regular expression the imported value must match (completely). Like the HTML 'pattern' attribute, an empty value
     * is not checked, and neither is a default from the body. See {@link #invalid}.
     * @since MMBase-1.9.8
     */
    public void setPattern(String p) throws JspTagException {
        pattern = getAttribute(p);
    }

    /**
     * The id of a datatype the imported value must be valid for: one defined with mm:datatype on this request, or one
     * from datatypes.xml. Empty values and defaults from the body are not checked. See {@link #invalid}.
     * @since MMBase-1.9.8
     */
    public void setDatatype(String d) throws JspTagException {
        datatype = getAttribute(d);
    }

    /**
     * From which external source
     */

    public void setFrom(String s) throws JspTagException {
        from = getAttribute(s);
    }



    @Override
    public int doStartTag() throws JspException {
        value = null;
        emptyValue = false;
        helper.setUse_Stack(false);
        helper.overrideWrite(false);
        log.trace("dostarttag of import");
        findWriter(false);

        if (getId() == null) {
            log.trace("No id was given, using externid ");
            useId = (String) externid.getValue(this);
        } else {
            useId = getId();
            if (log.isDebugEnabled()) log.trace("An id was given (" + id + ")");
        }


        if (externid != Attribute.NULL) {

            boolean res = reset.getBoolean(this, false);
            if (log.isDebugEnabled()) {
                log.trace("Externid was given " + externid.getString(this));
            }
            if (from.getString(this).length() == 0) {
                found = (getContextProvider().getContextContainer().findAndRegister(pageContext, externid.getString(this), useId, ! res) != null);
            } else {
                List<String> fromsList = from.getList(this);
                boolean searchThis =  fromsList.contains("this") || fromsList.contains("THIS");

                if (searchThis) {
                    res = true;
                }
                ContextContainer cc = getContextProvider().getContextContainer();
                for (String f : fromsList) {
                    int from = ContextContainer.stringToLocation(f);
                    Object result = cc.find(pageContext, from, externid.getString(this));
                    if (from == ContextContainer.LOCATION_THIS && result == null) {
                        result = cc.find(pageContext, from, useId);
                    }
                    if (result != null) {
                        if (! (from == ContextContainer.LOCATION_PARAMETERS || from == ContextContainer.LOCATION_MULTIPART)) {
                            helper.overrideNoImplicitList();
                        }
                        cc.register(useId, result, ! res);
                        found = true;
                        break;
                    }
                }
            }

            if (! found && required.getBoolean(this, false)) {
                String fromString = from.getString(this).toLowerCase();
                if (fromString.equals("session") && ((HttpServletRequest) pageContext.getRequest()).getSession(false) == null) {
                    throw new JspTagException("Required parameter '" + externid.getString(this) + "' not found in session, because there is no session");
                }
                throw new JspTagException("Required parameter '" + externid.getString(this) + "' not found " + (fromString.length() == 0 ? "anywhere" : ("in " + fromString)));
            }
            if (found) {
                value = getObject(useId);
                if (log.isDebugEnabled()) {
                    log.debug("found value for " + useId + " " + (value == null ? "" : value.getClass()) + " '" + value + "'");
                }
                if (emptyNumber(value)) {
                    // e.g. offset= for vartype="integer": if the body gives a default, that is used (see doEndTag)
                    emptyValue = true;
                } else {
                    validate(value);
                }
            }
        }
        if (emptyValue) {
            return EVAL_BODY_BUFFERED;
        } else if (found) {
            return SKIP_BODY;
        } else {
            setValue(null);
            return EVAL_BODY_BUFFERED;
        }

    }



    /**
     * Whether the value is an empty string, while the vartype is a number. Casting that is not well defined (-1, or
     * an exception for decimal), so if the body gives a default value, that is used instead.
     * @since MMBase-1.9.8
     */
    protected boolean emptyNumber(Object v) {
        if (! (v instanceof CharSequence) || ((CharSequence) v).toString().trim().length() > 0) {
            return false;
        }
        switch (helper.getVartype()) {
        case WriterHelper.TYPE_INTEGER:
        case WriterHelper.TYPE_LONG:
        case WriterHelper.TYPE_DOUBLE:
        case WriterHelper.TYPE_FLOAT:
        case WriterHelper.TYPE_DECIMAL:
            return true;
        default:
            return false;
        }
    }

    /**
     * Checks the found value against 'pattern' and 'datatype', if given. Empty values are not checked.
     * @since MMBase-1.9.8
     */
    protected void validate(Object v) throws JspException {
        if (v == null || (pattern == Attribute.NULL && datatype == Attribute.NULL)) {
            return;
        }
        String regexp = pattern.getString(this);
        java.util.regex.Pattern p = regexp.length() == 0 ? null : java.util.regex.Pattern.compile(regexp);
        DataType<?> dt = getValidationDataType();
        Collection<?> values = v instanceof Collection ? (Collection<?>) v : (v instanceof Object[] ? Arrays.asList((Object[]) v) : Collections.singletonList(v));
        for (Object o : values) {
            String s = o == null ? "" : o.toString();
            if (s.length() == 0) {
                continue;
            }
            if (p != null && ! p.matcher(s).matches()) {
                invalid("does not match " + regexp);
            }
            if (dt != null) {
                Collection<LocalizedString> errors = dt.castAndValidate(o, null, null);
                if (! errors.isEmpty()) {
                    invalid(LocalizedString.toStrings(errors, pageContext.getRequest().getLocale()).toString());
                }
            }
        }
    }

    /**
     * @since MMBase-1.9.8
     */
    protected DataType<?> getValidationDataType() throws JspTagException {
        String name = datatype.getString(this);
        if (name.length() == 0) {
            return null;
        }
        DataTypeCollector collector = DataTypeTag.getCollector(pageContext);
        DataType<?> dt = collector.getDataType(name);
        if (dt == null) {
            dt = DataTypes.getDataType(name);
        }
        if (dt == null) {
            throw new JspTagException("No datatype '" + name + "'");
        }
        return dt;
    }

    /**
     * The imported value is not valid. If the response is not yet committed, this responds 400 (Bad Request), so the
     * error page for that shows, and the rest of the page is skipped. Otherwise a {@link BadRequestException}
     * follows. The value itself is not in the message: error pages tend to show it unescaped.
     * @since MMBase-1.9.8
     */
    protected void invalid(String reason) throws JspException {
        String message = "Invalid value for '" + externid.getString(this) + "'";
        log.debug(message + " (" + reason + ")");
        HttpServletResponse response = (HttpServletResponse) pageContext.getResponse();
        if (! response.isCommitted()) {
            try {
                response.sendError(HttpServletResponse.SC_BAD_REQUEST, message);
            } catch (java.io.IOException ioe) {
                throw new TaglibException(ioe);
            }
            throw new SkipPageException();
        }
        throw new BadRequestException(message);
    }

    /**
     * Retrieves the value from the writer-helper, but escapes if necessary (using 'escape' attribute)
     * @since MMBase-1.7.2
     */
    protected void setValue(Object v, boolean noImplicitList) throws JspTagException {
        if (helper.getEscape() != null) {
            v = getEscapedValue(v);
            // Import may support odd types (like SerializalbeInputStream), which you'd better not escape
        }
        if (log.isDebugEnabled()) {
            log.debug("Setting " + v + " " + (v== null ? "NULL" : "" + v.getClass()));
        }
        helper.setValue(v, noImplicitList);
    }
    /**
     * @since MMBase-1.7.2
     */
    protected void setValue(Object v) throws JspTagException {
        setValue(v, WriterHelper.IMPLICITLIST);
    }


    public int doEndTag() throws JspTagException {
        if (emptyValue) {
            emptyValue = false;
            String body = bodyContent != null ? bodyContent.getString() : "";
            if (body.length() > 0) {
                log.debug("Empty value for numeric " + useId + ", using default '" + body + "'");
                found = false; // so the default from the body is used below
            }
        }
        if (found) {
            setValue(value, WriterHelper.NOIMPLICITLIST);
            log.debug("Set value for " + (value == null ? "" : value.getClass()) + " '" + value + "'");
            if (useId != null) {
                ContextContainer cc = getContextProvider().getContextContainer();
                Object helperValue  = helper.getValue();
                if (log.isDebugEnabled()) {
                    log.debug("Registering for " + useId + " " + (helperValue == null ? "" : helperValue.getClass()) + " '" + helperValue + "'");
                }
                cc.reregister(useId, helperValue);
            }
        } else {
            setValue(null);
        }
        value = null; // not needed anymore.
        if (log.isDebugEnabled()) {
            log.debug("endtag of import with id:" + id + " externid: " + externid.getString(this));
        }
        if (externid != Attribute.NULL) {
            if (! found ) {
                if (log.isDebugEnabled()) {
                    log.debug("External Id " + externid.getString(this) + " not found");
                }
                // try to find a default value in the body.
                Object body = bodyContent != null ? bodyContent.getString() : "";
                if (! "".equals(body)) { // hey, there is a body content!
                    if (log.isDebugEnabled()) {
                        log.debug("Found a default in the body (" + body + ")");
                    }
                    setValue(body);
                    getContextProvider().getContextContainer().reregister(useId, helper.getValue());
                }  else {
                    //  might be vartype="list" or so, still need to set
                    setValue(null);

                    getContextProvider().getContextContainer().reregister(useId, helper.getValue());
                }
            }
        } else { // get value from the body of the tag.
            setValue(bodyContent != null ? bodyContent.getString() : "");
            if (useId != null) {
                if (log.isDebugEnabled()) {
                    log.debug("Setting " + useId + " to " + helper.getValue());
                }
                boolean res = reset.getBoolean(this, false);
                // should this be more general? Also in other contextwriters?
                ContextProvider cp = getContextProvider();
                ContextContainer cc = cp.getContextContainer();
                Object prevEscaper =  (CharTransformer) pageContext.findAttribute(ContentTag.ESCAPER_KEY);
                CharTransformer escaper = helper.getEscaper();
                log.debug("Found " + escaper + " from attribute");
                pageContext.setAttribute(ContentTag.ESCAPER_KEY, escaper, PageContext.REQUEST_SCOPE);
                if (log.isDebugEnabled()) {
                    log.debug("registering in " + cp + " with container " + cc);
                }
                cc.register(useId, helper, !res);
                pageContext.setAttribute(ContentTag.ESCAPER_KEY, prevEscaper, PageContext.REQUEST_SCOPE);


            } else {
                if (helper.getJspvar() == null) {
                    found = false; // for use next time
                    useId = null;
                    throw new JspTagException("Attributes externid, id and jspvar cannot be all missing");
                }
            }
        }
        found = false; // for use next time
        useId = null;
        bodyContent = null;
        helper.doEndTag();
        log.debug("end of importag");
        super.doEndTag();
        return EVAL_PAGE;
    }


}
