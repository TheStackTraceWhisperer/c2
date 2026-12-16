package catalyst.dat;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Enforces strict purity for {@code ffxi-dat} ({@code catalyst.dat.*}): binary DAT codecs and
 * immutable data models remain decoupled from simulation, rendering, networking, and server runtimes.
 */
@AnalyzeClasses(packages = "catalyst.dat", importOptions = ImportOption.DoNotIncludeTests.class)
public class FfxiDatArchitectureTest {

    @ArchTest
    static final ArchRule dat_packages_must_be_free_of_cycles =
            slices().matching("catalyst.dat.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule dat_must_not_depend_on_simulation_rendering_or_ui =
            noClasses().should().dependOnClassesThat().resideInAnyPackage(
                    "catalyst.sim..",
                    "catalyst.client..",
                    "org.lwjgl..",
                    "imgui..",
                    "java.awt..",
                    "javax.swing..",
                    "javax.imageio.."
            );

    @ArchTest
    static final ArchRule dat_must_not_depend_on_networking_di_or_server_modules =
            noClasses().should().dependOnClassesThat().resideInAnyPackage(
                    "io.micronaut..",
                    "io.netty..",
                    "jakarta.inject..",
                    "io.fabric8..",
                    "org.apache.fory..",
                    "catalyst.protocol..",
                    "catalyst.server..",
                    "catalyst.operator..",
                    "catalyst.data.."
            );
}
