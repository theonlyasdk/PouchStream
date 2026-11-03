package com.asdk.media.pouchstream;

import org.junit.Test;

import java.io.ByteArrayInputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public class PouchServerBodyLimitTest {

    @Test
    public void testReadAllAcceptsBodyAtLimit() throws Exception {
        byte[] data = new byte[PouchServer.MAX_REQUEST_BODY_BYTES];
        byte[] result = PouchServer.readAll(new ByteArrayInputStream(data));
        assertEquals(data.length, result.length);
    }

    @Test
    public void testReadAllRejectsBodyOverLimit() {
        byte[] data = new byte[PouchServer.MAX_REQUEST_BODY_BYTES + 1];
        try {
            PouchServer.readAll(new ByteArrayInputStream(data));
            fail("Expected PayloadTooLargeException");
        } catch (PouchServer.PayloadTooLargeException expected) {
            // Expected: the body must be rejected before it can exhaust the heap.
        } catch (Exception e) {
            fail("Unexpected exception: " + e);
        }
    }
}
