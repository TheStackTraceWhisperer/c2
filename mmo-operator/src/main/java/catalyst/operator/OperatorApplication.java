package catalyst.operator;

import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.Micronaut;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class OperatorApplication {

  public static void main(String[] args) {
    try (ApplicationContext context = Micronaut.build(args)
        .mainClass(OperatorApplication.class)
        .defaultEnvironments("operator")
        .packages("catalyst.operator", "catalyst.data")
        .start()) {
      log.info("Operator started with active environments: {}. Reconciling fleet...",
          context.getEnvironment().getActiveNames());
      Thread.currentThread().join();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      log.info("Operator interrupted.");
    } catch (Exception e) {
      log.error("Error running operator", e);
    }
  }
}
