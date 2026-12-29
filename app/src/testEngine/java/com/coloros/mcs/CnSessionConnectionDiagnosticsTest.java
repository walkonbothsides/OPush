package com.coloros.mcs;

import static org.junit.Assert.assertEquals;

import java.net.ProtocolException;
import org.junit.Test;

public class CnSessionConnectionDiagnosticsTest {
    @Test public void undecodablePublishesHaveStableDistinctRetryIdentities() throws Exception {
        String first = CnSessionConnection.failureFingerprint(2, new byte[]{1, 2});
        assertEquals(first, CnSessionConnection.failureFingerprint(2, new byte[]{1, 2}));
        org.junit.Assert.assertNotEquals(first, CnSessionConnection.failureFingerprint(2, new byte[]{1, 3}));
        org.junit.Assert.assertNotEquals(first, CnSessionConnection.failureFingerprint(3, new byte[]{1, 2}));
    }

    @Test public void publishDecryptKeepsTheSpecificProtocolCode() {
        assertEquals("PUSH_PROTO_UNSUPPORTED_VARIANT", CnSessionConnection.protocolFailureCode(
                new ProtocolException("PUSH_PROTO_UNSUPPORTED_VARIANT"), "PUBLISH_DECRYPT"));
        assertEquals("DOWNLINK_CIPHERTEXT", CnSessionConnection.protocolFailureCode(
                new RuntimeException(new ProtocolException("DOWNLINK_CIPHERTEXT")), "PUBLISH_DECRYPT"));
    }

    @Test public void receiptValidationKeepsItsProtocolCode() {
        assertEquals("NOTIFICATION_CURSOR_CONFLICT", CnSessionConnection.protocolFailureCode(
                new ProtocolException("NOTIFICATION_CURSOR_CONFLICT"),
                "NOTIFICATION_VALIDATE_RENDER_COMMIT"));
    }

    @Test public void unrelatedStagesAndUnstructuredFailuresStayUnclassified() {
        assertEquals("none", CnSessionConnection.protocolFailureCode(
                new ProtocolException("PUSH_PROTO_UNSUPPORTED_VARIANT"), "PUBLISH_ACK_WRITE"));
        assertEquals("PUBLISH_DECRYPT_FAILED", CnSessionConnection.protocolFailureCode(
                new ProtocolException("private-token"), "PUBLISH_DECRYPT"));
        assertEquals("PUBLISH_DECRYPT_FAILED", CnSessionConnection.protocolFailureCode(
                new IllegalStateException("PUSH_PROTO_UNSUPPORTED_VARIANT"), "PUBLISH_DECRYPT"));
    }

    @Test public void cryptoFailureAtDecryptStillHasAStableReason() {
        assertEquals("PUBLISH_DECRYPT_FAILED", CnSessionConnection.protocolFailureCode(
                new javax.crypto.BadPaddingException("Given final block not properly padded"),
                "PUBLISH_DECRYPT"));
        assertEquals("none", CnSessionConnection.protocolFailureCode(
                new javax.crypto.BadPaddingException("Given final block not properly padded"),
                "NOTIFICATION_VALIDATE_RENDER_COMMIT"));
    }

    @Test public void publishFrameDetailReportsShapeWithoutPayload() {
        assertEquals("  channel=1  type=3  bytes=1040  aligned=true  cursor=73",
                CnSessionConnection.publishFrameDetail(1, 3, 1040, 73));
        assertEquals("  channel=1  type=3  bytes=1039  aligned=false  cursor=73",
                CnSessionConnection.publishFrameDetail(1, 3, 1039, 73));
    }
}
