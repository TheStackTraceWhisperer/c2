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
@ConfigurationProperties("app.world")
public class WorldServerProperties {

  @NotBlank
  private String host;

  @Min(1)
  private int port;

  @Min(1)
  private int realmId = 1;
}