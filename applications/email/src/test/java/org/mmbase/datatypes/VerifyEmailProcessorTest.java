/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.datatypes;

import org.junit.Test;
import static org.junit.Assert.*;

public class VerifyEmailProcessorTest {

    @Test
    public void getAddress() {
        assertEquals("info@openbeelden.nl", VerifyEmailProcessor.getAddress("info@openbeelden.nl"));
        assertEquals("info@openbeelden.nl", VerifyEmailProcessor.getAddress("  info@openbeelden.nl "));
        assertEquals("info@openbeelden.nl", VerifyEmailProcessor.getAddress("Open Beelden <info@openbeelden.nl>"));
        assertEquals("info@openbeelden.nl", VerifyEmailProcessor.getAddress("\"Beelden, Open\" <info@openbeelden.nl>"));
        assertEquals("a@example.org", VerifyEmailProcessor.getAddress("A <a@example.org>, B <b@example.org>"));
        assertEquals("a@example.org", VerifyEmailProcessor.getAddress("a@example.org, b@example.org"));
    }

    @Test
    public void getAddressNone() {
        assertNull(VerifyEmailProcessor.getAddress(null));
        assertNull(VerifyEmailProcessor.getAddress(""));
        assertNull(VerifyEmailProcessor.getAddress("Open Beelden"));
        assertNull(VerifyEmailProcessor.getAddress("Open Beelden <>"));
    }
}
