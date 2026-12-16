package catalyst.server;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Enforces service-to-service isolation, gateway relay purity, client/operator decoupling,
 * and cycle freedom inside {@code server-modulith} ({@code catalyst.server.*}).
 */
@AnalyzeClasses(packages = "catalyst.server", importOptions = ImportOption.DoNotIncludeTests.class)
public class ServerArchitectureTest {

  // --- 1. Service-to-Service Isolation Rules (Handler & Registry Level) ---

  @ArchTest
  static final ArchRule world_should_not_depend_on_other_services =
    noClasses().that().resideInAnyPackage("catalyst.server.world.handler..", "catalyst.server.world.registry..", "catalyst.server.world")
      .should().dependOnClassesThat().resideInAnyPackage(
        "catalyst.server.login.handler..", "catalyst.server.login.auth..", "catalyst.server.login",
        "catalyst.server.lobby.handler..", "catalyst.server.lobby.registry..", "catalyst.server.lobby",
        "catalyst.server.zone.handler..", "catalyst.server.zone.engine..", "catalyst.server.zone.spatial..", "catalyst.server.zone.collision..", "catalyst.server.zone.patrol..", "catalyst.server.zone.state..", "catalyst.server.zone",
        "catalyst.server.gateway.."
      );

  @ArchTest
  static final ArchRule zone_should_not_depend_on_other_services =
    noClasses().that().resideInAnyPackage("catalyst.server.zone.handler..", "catalyst.server.zone.engine..", "catalyst.server.zone.spatial..", "catalyst.server.zone.collision..", "catalyst.server.zone.patrol..", "catalyst.server.zone.state..", "catalyst.server.zone")
      .should().dependOnClassesThat().resideInAnyPackage(
        "catalyst.server.login.handler..", "catalyst.server.login.auth..", "catalyst.server.login",
        "catalyst.server.lobby.handler..", "catalyst.server.lobby.registry..", "catalyst.server.lobby",
        "catalyst.server.world.handler..", "catalyst.server.world.registry..", "catalyst.server.world",
        "catalyst.server.gateway.."
      );

  @ArchTest
  static final ArchRule lobby_should_not_depend_on_other_services =
    noClasses().that().resideInAnyPackage("catalyst.server.lobby.handler..", "catalyst.server.lobby.registry..", "catalyst.server.lobby")
      .should().dependOnClassesThat().resideInAnyPackage(
        "catalyst.server.login.handler..", "catalyst.server.login.auth..", "catalyst.server.login",
        "catalyst.server.world.handler..", "catalyst.server.world.registry..", "catalyst.server.world",
        "catalyst.server.zone.handler..", "catalyst.server.zone.engine..", "catalyst.server.zone.spatial..", "catalyst.server.zone.collision..", "catalyst.server.zone.patrol..", "catalyst.server.zone.state..", "catalyst.server.zone",
        "catalyst.server.gateway.."
      );

  @ArchTest
  static final ArchRule login_should_not_depend_on_other_services =
    noClasses().that().resideInAnyPackage("catalyst.server.login.handler..", "catalyst.server.login.auth..", "catalyst.server.login")
      .should().dependOnClassesThat().resideInAnyPackage(
        "catalyst.server.lobby.handler..", "catalyst.server.lobby.registry..", "catalyst.server.lobby",
        "catalyst.server.world.handler..", "catalyst.server.world.registry..", "catalyst.server.world",
        "catalyst.server.zone.handler..", "catalyst.server.zone.engine..", "catalyst.server.zone.spatial..", "catalyst.server.zone.collision..", "catalyst.server.zone.patrol..", "catalyst.server.zone.state..", "catalyst.server.zone",
        "catalyst.server.gateway.."
      );

  // --- 2. Edge Gateway Isolation Rules ---

  @ArchTest
  static final ArchRule gateway_should_only_relay_and_not_touch_domain_handlers =
    noClasses().that().resideInAPackage("catalyst.server.gateway..")
      .should().dependOnClassesThat().resideInAnyPackage(
        "catalyst.server.login.handler..",
        "catalyst.server.login.auth..",
        "catalyst.server.lobby.handler..",
        "catalyst.server.world.handler..",
        "catalyst.server.zone.handler..",
        "catalyst.server.world.registry..",
        "catalyst.server.zone.engine..",
        "catalyst.server.repository.."
      );

  // --- 3. Client, Operator & UI Isolation ---

  @ArchTest
  static final ArchRule server_must_never_depend_on_client_operator_or_k8s =
    noClasses().should().dependOnClassesThat().resideInAnyPackage(
      "catalyst.client..",
      "catalyst.operator..",
      "io.fabric8..",
      "org.lwjgl..",
      "imgui.."
    );

  // --- 4. Package Cycle Freedom ---

  @ArchTest
  static final ArchRule server_modulith_packages_must_be_free_of_cycles =
    slices().matching("catalyst.server.(**)").should().beFreeOfCycles();
}
