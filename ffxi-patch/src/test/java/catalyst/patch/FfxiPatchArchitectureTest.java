package catalyst.patch;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Enforces strict leaf-module purity and acyclic packages for {@code ffxi-patch}.
 */
@AnalyzeClasses(packages = "catalyst.patch", importOptions = ImportOption.DoNotIncludeTests.class)
public class FfxiPatchArchitectureTest {

  @ArchTest
  static final ArchRule patch_packages_must_be_free_of_cycles =
      slices().matching("catalyst.patch.(*)..").should().beFreeOfCycles();

  @ArchTest
  static final ArchRule patch_must_not_depend_on_other_catalyst_modules_or_heavy_frameworks =
      noClasses().should().dependOnClassesThat().resideInAnyPackage(
          "io.micronaut..",
          "jakarta.inject..",
          "io.netty..",
          "org.apache.fory..",
          "org.lwjgl..",
          "imgui..",
          "io.fabric8..",
          "catalyst.dat..",
          "catalyst.sim..",
          "catalyst.protocol..",
          "catalyst.client..",
          "catalyst.server..",
          "catalyst.operator..",
          "catalyst.data..");
}
