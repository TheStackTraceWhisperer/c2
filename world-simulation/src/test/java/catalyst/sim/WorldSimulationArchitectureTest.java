package catalyst.sim;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Enforces deterministic physics & collision purity in {@code world-simulation} ({@code catalyst.sim.*}):
 * zero networking, JDBC, OpenGL, UI, or non-geometry/model DAT internals.
 */
@AnalyzeClasses(packages = "catalyst.sim", importOptions = ImportOption.DoNotIncludeTests.class)
public class WorldSimulationArchitectureTest {

    @ArchTest
    static final ArchRule sim_packages_must_be_free_of_cycles =
            slices().matching("catalyst.sim.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule sim_must_not_depend_on_rendering_networking_or_persistence =
            noClasses().should().dependOnClassesThat().resideInAnyPackage(
                    "org.lwjgl..",
                    "imgui..",
                    "io.netty..",
                    "io.micronaut..",
                    "jakarta.inject..",
                    "io.fabric8..",
                    "org.apache.fory..",
                    "java.sql..",
                    "javax.sql..",
                    "catalyst.client..",
                    "catalyst.protocol..",
                    "catalyst.server..",
                    "catalyst.operator..",
                    "catalyst.data.."
            );

    @ArchTest
    static final ArchRule sim_must_not_depend_on_ffxi_dat_module =
            noClasses().should().dependOnClassesThat().resideInAnyPackage("catalyst.dat..");
}
