/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.bridge.jsp.taglib;

import org.mmbase.datatypes.*;
import org.mmbase.datatypes.util.xml.*;
import org.mmbase.bridge.jsp.taglib.util.*;

import org.mmbase.util.xml.EntityResolver;
import org.mmbase.util.xml.ErrorHandler;

import java.io.StringReader;


import org. w3c.dom.Element;
import org.xml.sax.InputSource;
import javax.xml.parsers.DocumentBuilder;

import javax.servlet.jsp.*;
import javax.servlet.http.*;
import org.mmbase.util.logging.Logger;
import org.mmbase.util.logging.Logging;

/**
 * This tags produces request scoped new datatypes. (To be used in conjuction with mm:fieldinfo datatype='')
 * @author Michiel Meeuwissen
 * @version $Id$
 * @since MMBase-1.8.7
 */
public class DataTypeTag extends CloudReferrerTag {
    private static final Logger log = Logging.getLoggerInstance(DataTypeTag.class);

    public static final String KEY = "org.mmbase.taglib.datatypecollector";

    private Attribute base = Attribute.NULL;
    private Attribute nodeManager = Attribute.NULL;
    private Attribute field = Attribute.NULL;

    public void setBase(String b) throws JspTagException {
        base = getAttribute(b, true);
    }

    public void setNodemanager(String n) throws JspTagException {
        nodeManager = getAttribute(n, true);
    }
    public void setField(String f) throws JspTagException {
        field = getAttribute(f, true);
    }




    /**
     * @since MMBase-1.9.4
     */
    public static DataTypeCollector getCollector(PageContext pageContext) {
        // Not request.getSession(false): a page with session="false" has no session scope, even if the request has a session
        HttpSession session = pageContext.getSession();
        int scope = session == null ? PageContext.REQUEST_SCOPE : PageContext.SESSION_SCOPE;
        DataTypeCollector collector = (DataTypeCollector) pageContext.getAttribute(KEY, scope);
        if (collector == null) {
            collector = new DataTypeCollector(new Object());
            pageContext.setAttribute(KEY, collector, scope);

        }
        return collector;
    }
    protected  DataTypeCollector getCollector() {
        return getCollector(pageContext);
    }
    /**
     *
     **/
    @Override
    public int doStartTag() throws JspTagException{
        return EVAL_BODY_BUFFERED;
    }
    private String body;

    @Override
    public int doAfterBody() throws JspTagException {
        if (bodyContent != null) body = bodyContent.getString();
        return SKIP_BODY;
    }

    private static String ATTR =
        "xmlns=\"" + DataTypeReader.NAMESPACE_DATATYPES + "\" " +
        "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" " +
        "xsi:schemaLocation=\"" + DataTypeReader.NAMESPACE_DATATYPES + " " + DataTypeReader.NAMESPACE_DATATYPES + ".xsd\"";

    protected BasicDataType getBaseDataType(DataTypeCollector collector) throws JspTagException {
        if (base == Attribute.NULL) {
            String nm = nodeManager.getString(this);
            if ("".equals(nm)) throw new JspTagException("Should specify either 'base' or 'nodemanager' attribute");
            String fn = field.getString(this);
            if ("".equals(fn)) throw new JspTagException("Attribute 'field' is required when using 'nodemanager' attribute");
            return (BasicDataType) getCloudVar().getNodeManager(nm).getField(fn).getDataType();
        } else {
            BasicDataType dt = collector.getDataType(base.getString(this), true);
            if (dt == null) throw new JspTagException("No datatype with id '" + base.getString(this) + "' found");
            return dt;
        }
    }

    /**
     * Datatype definitions that were validated already. Validating against the XSD (loading and compiling the schema)
     * costs much more than parsing, and the same definitions are typically used on every request of a page.
     */
    private static final java.util.Set<String> VALIDATED = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    private static final int MAX_VALIDATED = 1000;

    @Override
    public int doEndTag() throws JspTagException {
        StringBuilder buf = new StringBuilder("<datatype base=\"");
        buf.append(base.getString(this)).append("\" id=\"").append(getId()).append("\" ").append(ATTR).append(">");
        if (body != null) buf.append(body);
        buf.append("</datatype>");
        try {
            final String xml = buf.toString();
            final boolean validate = ! VALIDATED.contains(xml);
            final DocumentBuilder dbuilder;
            if (validate) {
                org.xml.sax.ErrorHandler errorHandler = new ErrorHandler(false, ErrorHandler.WARNING);
                org.xml.sax.EntityResolver resolver = new EntityResolver(true, DataTypeReader.class);
                dbuilder = org.mmbase.util.xml.DocumentReader.getDocumentBuilder(true, true, errorHandler, resolver);
            } else {
                // validated before. The schema has no default values, so the document is the same without validation
                dbuilder = org.mmbase.util.xml.DocumentReader.newDocumentBuilder(false, false, true);
            }
            Element element = dbuilder.parse(new InputSource(new StringReader(xml))).getDocumentElement();
            if (validate) {
                if (VALIDATED.size() >= MAX_VALIDATED) {
                    VALIDATED.clear();
                }
                VALIDATED.add(xml);
            }
            DataTypeCollector collector = getCollector();
            BasicDataType dt = DataTypeReader.readDataType(element, getBaseDataType(collector), collector).dataType;
            collector.finish(dt);
            getContextProvider().getContextContainer().register(getId(), dt);
            BasicDataType old  = collector.addDataType(dt);
            if (log.isDebugEnabled()) {
                log.debug("Created " + dt);
                log.debug("In " + collector.getDataTypes());
            }
        } catch (org.mmbase.datatypes.util.xml.DependencyException de) {
            throw new TaglibException(de);
        } catch (org.xml.sax.SAXException se) {
            throw new TaglibException("" + buf + ":" + se.getMessage(), se);
        } catch (java.io.IOException ioe) {
            throw new TaglibException(ioe);
        } catch (javax.xml.parsers.ParserConfigurationException pce) {
            throw new TaglibException(pce);
        }
        body = null;
        return super.doEndTag();
    }




}

