package catalyst.operator;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Enforces isolation for {@code mmo-operator} ({@code catalyst.operator.*}): only depends on
 * {@code catalyst.data.*} shared persistence, Kubernetes client, and Micronaut runtime.
 */
@AnalyzeClasses(packages = "catalyst.operator", importOptions = ImportOption.DoNotIncludeTests.class)
public class MmoOperatorArchitectureTest {

  @ArchTest
  static final ArchRule operator_packages_must_be_free_of_cycles =
      slices().matching("catalyst.operator.(*)..").should().beFreeOfCycles().allowEmptyShould(true);

  @ArchTest
  static final ArchRule operator_must_not_depend_on_server_protocol_or_client_modules =
      noClasses().should().dependOnClassesThat().resideInAnyPackage(
          "catalyst.server..",
          "catalyst.protocol..",
          "catalyst.dat..",
          "catalyst.sim..",
          "catalyst.client..",
          "io.netty.incubator.codec.quic..",
          "org.apache.fory..",
          "org.flywaydb..",
          "org.lwjgl..",
          "imgui.."
      );
}
