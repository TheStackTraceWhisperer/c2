package catalyst.server.gateway;

import catalyst.protocol.ProtocolConstants;
import io.micronaut.core.annotation.Nullable;
import io.netty.handler.ssl.util.SelfSignedCertificate;
import io.netty.incubator.codec.quic.QuicSslContext;
import io.netty.incubator.codec.quic.QuicSslContextBuilder;
import lombok.extern.slf4j.Slf4j;

import java.io.File;

/**
 * Builds the server {@link QuicSslContext} for {@link QuicGateway} from mounted TLS files when
 * present, falling back to an ephemeral self-signed certificate for local/test runs.
 */
@Slf4j
public final class GatewayTlsContextFactory {

  private GatewayTlsContextFactory() {}

  /**
   * Builds the QUIC server SSL context from {@code certPath}/{@code keyPath} if both exist, or a
   * self-signed certificate otherwise.
   */
  public static QuicSslContext buildServerSslContext(
      @Nullable String certPath, @Nullable String keyPath) throws Exception {
    if (hasText(certPath) && hasText(keyPath)) {
      File certFile = new File(certPath);
      File keyFile = new File(keyPath);
      if (certFile.isFile() && keyFile.isFile()) {
        log.info("[GATEWAY] Loading QUIC server TLS certificate from {} and key {}", certPath, keyPath);
        return QuicSslContextBuilder.forServer(keyFile, null, certFile)
            .applicationProtocols(ProtocolConstants.ALPN_PROTOCOL)
            .build();
      }
      log.warn("[GATEWAY] Configured TLS files missing (cert={}, key={}); falling back to self-signed cert",
          certPath, keyPath);
    }
    SelfSignedCertificate cert = new SelfSignedCertificate();
    return QuicSslContextBuilder.forServer(cert.key(), null, cert.cert())
        .applicationProtocols(ProtocolConstants.ALPN_PROTOCOL)
        .build();
  }

  private static boolean hasText(@Nullable String value) {
    return value != null && !value.isBlank();
  }
}
