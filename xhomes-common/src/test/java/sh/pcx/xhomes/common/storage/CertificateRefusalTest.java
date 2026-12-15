package sh.pcx.xhomes.common.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.util.List;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.Test;

/**
 * A connection refused because the database server's certificate did not pass the check is
 * explained in plain words before the driver's text; every other failure is the driver's text alone.
 */
class CertificateRefusalTest {

    private static Throwable wrapped(Throwable root) {
        SSLHandshakeException handshake = new SSLHandshakeException("PKIX path validation failed");
        handshake.initCause(root);
        return new SQLNonTransientConnectionException("Communications link failure", handshake);
    }

    @Test
    void aCertificateThatDoesNotVerifyIsExplainedThenTheDriverSpeaks() {
        List<Throwable> refusals = List.of(
                // Connector/J 8/9: an untrusted self-signed certificate
                wrapped(new CertPathValidatorException("Path does not chain with any of the trust anchors")),
                // the host name check
                wrapped(new CertificateException("No subject alternative names matching IP address 127.0.0.1 found")),
                // known by its type alone
                new SQLException("Communications link failure",
                        new javax.net.ssl.SSLPeerUnverifiedException("peer not authenticated")),
                // MariaDB Connector/J: one message, no cause
                new SQLNonTransientConnectionException("Could not connect to localhost:3306 : PKIX path building "
                        + "failed: unable to find valid certification path to requested target"));
        for (Throwable refusal : refusals) {
            String message = DataSources.rootMessage(refusal);
            assertTrue(message.startsWith("The database server's certificate could not be verified, so xHomes "
                    + "refused the connection"), message);
            assertTrue(message.contains("storage.mysql.ssl-verify"), message);
            assertTrue(message.contains("trust store") && message.contains("trustCertificateKeyStoreUrl")
                    && message.contains("serverSslCert"), message);
            assertTrue(message.contains("https://docs.pcx.sh/xhomes/"), message);
            Throwable root = refusal;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            assertTrue(message.endsWith("The driver said: " + root.getMessage()), message);
        }
    }

    @Test
    void otherFailuresAreTheDriversTextAlone() {
        assertEquals("Access denied for user 'xhomes'@'localhost'",
                DataSources.rootMessage(new SQLException("Access denied for user 'xhomes'@'localhost'")));
        assertEquals("Remote host terminated the handshake", DataSources.rootMessage(new SQLException("link failure",
                new SSLHandshakeException("Remote host terminated the handshake"))));
        assertEquals("Connection refused", DataSources.rootMessage(new SQLException("x",
                new java.net.ConnectException("Connection refused"))));
    }
}
