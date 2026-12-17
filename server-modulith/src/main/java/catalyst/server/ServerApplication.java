package catalyst.server;

import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.Micronaut;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class ServerApplication {

  public static void main(String[] args) {
    try (ApplicationContext context = Micronaut.build(args)
        .mainClass(ServerApplication.class)
        .packages("catalyst.server", "catalyst.data")
        .start()) {
      if (context.getEnvironment().getActiveNames().contains("migrate")) {
        log.info("Database migrations complete; exiting migrate mode.");
        return;
      }
      log.info("Server started with active environments: {}. Waiting for connections...",
          context.getEnvironment().getActiveNames());
      Thread.currentThread().join();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      log.info("Server interrupted.");
    } catch (Exception e) {
      log.error("Error running server", e);
    }
  }
}
