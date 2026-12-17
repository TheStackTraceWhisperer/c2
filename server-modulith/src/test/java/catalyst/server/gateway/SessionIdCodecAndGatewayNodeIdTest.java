package catalyst.server.gateway;

import catalyst.server.core.SessionIdCodec;
import catalyst.server.gateway.session.GatewayNodeIdResolver;
import catalyst.server.gateway.session.SessionIdGenerator;
import io.netty.handler.ssl.util.SelfSignedCertificate;
import io.netty.incubator.codec.quic.QuicSslContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class SessionIdCodecAndGatewayNodeIdTest {

  @Test
  @DisplayName("SessionIdCodec round-trips gateway node IDs embedded by SessionIdGenerator")
  void testSnowflakeNodeIdRoundTrip() {
    int[] nodeIds = {0, 1, 7, 512, 1023};
    for (int nodeId : nodeIds) {
      SessionIdGenerator generator = new SessionIdGenerator(nodeId);
      long sid1 = generator.nextSessionId();
      long sid2 = generator.nextSessionId();

      assertThat(sid2).isGreaterThan(sid1);
      assertThat(SessionIdCodec.extractGatewayNodeId(sid1)).isEqualTo(nodeId);
      assertThat(SessionIdCodec.extractGatewayNodeId(sid2)).isEqualTo(nodeId);
    }
  }

  @Test
  @DisplayName("GatewayNodeIdResolver extracts StatefulSet ordinals and falls back cleanly on invalid inputs")
  void testGatewayNodeIdResolver() {
    assertThat(GatewayNodeIdResolver.resolve(1, "gateway-0")).isZero();
    assertThat(GatewayNodeIdResolver.resolve(1, "gateway-12")).isEqualTo(12);
    assertThat(GatewayNodeIdResolver.resolve(1, "mmo-gateway-1023")).isEqualTo(1023);
    assertThat(GatewayNodeIdResolver.resolve(5, null)).isEqualTo(5);
    assertThat(GatewayNodeIdResolver.resolve(5, "")).isEqualTo(5);
    assertThat(GatewayNodeIdResolver.resolve(5, "gateway-abc")).isEqualTo(5);
    assertThat(GatewayNodeIdResolver.resolve(5, "gateway-1024")).isEqualTo(5);
    assertThat(GatewayNodeIdResolver.resolve(5, "gateway")).isEqualTo(5);
  }

  @Test
  @DisplayName("GatewayTlsContextFactory builds QuicSslContext from mounted files and falls back when missing")
  void testTlsContextFactory(@TempDir Path tempDir) throws Exception {
    QuicSslContext fallback = GatewayTlsContextFactory.buildServerSslContext(null, null);
    assertThat(fallback).isNotNull();

    QuicSslContext missingFiles = GatewayTlsContextFactory.buildServerSslContext(
        tempDir.resolve("missing.crt").toString(),
        tempDir.resolve("missing.key").toString()
    );
    assertThat(missingFiles).isNotNull();

    SelfSignedCertificate cert = new SelfSignedCertificate();
    Path certCopy = tempDir.resolve("tls.crt");
    Path keyCopy = tempDir.resolve("tls.key");
    Files.copy(cert.certificate().toPath(), certCopy);
    Files.copy(cert.privateKey().toPath(), keyCopy);

    QuicSslContext loaded = GatewayTlsContextFactory.buildServerSslContext(
        certCopy.toString(), keyCopy.toString());
    assertThat(loaded).isNotNull();
  }
}
