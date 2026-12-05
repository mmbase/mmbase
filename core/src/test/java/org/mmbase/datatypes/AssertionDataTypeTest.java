/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.datatypes;

import java.io.*;
import java.util.*;

import org.junit.BeforeClass;
import org.junit.Test;
import org.mmbase.datatypes.util.xml.DataTypeReader;
import org.mmbase.util.LocalizedString;
import org.mmbase.util.xml.DocumentReader;
import org.mmbase.util.xml.XMLWriter;
import org.xml.sax.InputSource;

import static org.junit.Assert.*;

/**
 * The 'assertion' restriction (like XSD 1.1 xs:assertion).
 * @since MMBase-1.9.8
 */
public class AssertionDataTypeTest {

    @BeforeClass
    public static void setUp() throws Exception {
        LocalizedString.setDefault(new Locale("en"));
        System.setProperty("mmbase.defaultcloudcontext", "mock:local");
        DataTypes.initialize();
    }

    private static final String NS = "xmlns=\"" + DataTypeReader.NAMESPACE_DATATYPES + "\"";

    private BasicDataType<?> read(String base, String body) throws Exception {
        String xml = "<datatype " + NS + " id=\"test\" base=\"" + base + "\">" + body + "</datatype>";
        DocumentReader reader = new DocumentReader(new InputSource(new StringReader(xml)), false, DataTypeReader.class);
        BasicDataType<?> baseType = (BasicDataType<?>) DataTypes.getDataType(base);
        return DataTypeReader.readDataType(reader.getDocument().getDocumentElement(), baseType, null).dataType;
    }

    private static boolean valid(DataType<?> dt, Object value) {
        return dt.castAndValidate(value, null, null).isEmpty();
    }

    @Test
    public void multipleOf5() throws Exception {
        BasicDataType<?> dt = read("integer", "<assertion test=\"$value mod 5 = 0\" />");
        assertTrue(valid(dt, "0"));
        assertTrue(valid(dt, "10"));
        assertTrue(valid(dt, 25));
        assertFalse(valid(dt, "12"));
        assertFalse(valid(dt, "abc"));
        assertTrue(valid(dt, null));
        Collection<LocalizedString> errors = dt.castAndValidate("12", null, null);
        assertEquals("The value does not satisfy $value mod 5 = 0.", errors.iterator().next().get(new Locale("en")));
    }

    @Test
    public void combined() throws Exception {
        BasicDataType<?> dt = read("integer", "<minInclusive value=\"0\" /><assertion test=\"$value mod 30 = 0\" /><assertion test=\"$value &lt;= 300\" />");
        assertTrue(valid(dt, "0"));
        assertTrue(valid(dt, "300"));
        assertFalse(valid(dt, "330"));
        assertFalse(valid(dt, "-30"));
        assertFalse(valid(dt, "10"));
    }

    @Test
    public void string() throws Exception {
        BasicDataType<?> dt = read("string", "<assertion test=\"string-length($value) = 3 and starts-with($value, 'a')\" />");
        assertTrue(valid(dt, "abc"));
        assertFalse(valid(dt, "abcd"));
        assertFalse(valid(dt, "bcd"));
    }

    @Test
    public void description() throws Exception {
        BasicDataType<?> dt = read("integer", "<assertion test=\"$value mod 2 = 0\"><description xml:lang=\"en\">Must be even</description></assertion>");
        assertEquals("Must be even", dt.castAndValidate("3", null, null).iterator().next().get(new Locale("en")));
    }

    @Test
    public void invalidExpression() throws Exception {
        BasicDataType<?> dt = read("integer", "<assertion test=\"$value mod\" />");
        assertFalse(valid(dt, "3"));
    }

    @Test
    public void inheritAndClone() throws Exception {
        BasicDataType<?> dt = read("integer", "<assertion test=\"$value mod 5 = 0\" />");
        BasicDataType<?> clone = dt.clone("clone");
        assertFalse(valid(clone, "12"));
        assertTrue(valid(clone, "15"));
        clone.addAssertion("$value > 10");
        assertFalse(valid(clone, "5"));
        assertTrue(valid(dt, "5"));
    }

    @Test
    public void serialize() throws Exception {
        BasicDataType<?> dt = read("integer", "<assertion test=\"$value mod 5 = 0\" />");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(dt);
        }
        BasicDataType<?> copy;
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            copy = (BasicDataType<?>) in.readObject();
        }
        assertFalse(valid(copy, "12"));
        assertTrue(valid(copy, "15"));
        assertEquals("$value mod 5 = 0", copy.getAssertionRestriction().getValue());
    }

    @Test
    public void toXml() throws Exception {
        BasicDataType<?> dt = read("integer", "<assertion test=\"$value mod 5 = 0\" />").clone();
        dt.setXml(null);
        String xml = XMLWriter.write(dt.toXml());
        assertTrue(xml, xml.contains("test=\"$value mod 5 = 0\""));
    }
}
