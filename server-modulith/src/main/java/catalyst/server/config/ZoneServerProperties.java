package catalyst.server.config;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.annotation.Introspected;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Introspected
@ConfigurationProperties("app.zone")
public class ZoneServerProperties {

  @NotBlank
  private String host;

  @Min(1)
  private int port;

  @Min(1)
  private int zoneId;

  private String assetPath = "";

  private boolean collisionEnabled = true;

  private float maxStepHeight = 1.2f;

  private float maxJumpHeight = 3.5f;

  private boolean npcPatrolsEnabled = true;
}