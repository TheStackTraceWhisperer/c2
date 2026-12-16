package catalyst.protocol;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Enforces isolation for {@code game-protocol} ({@code catalyst.protocol.*}): wire envelopes,
 * Fory codecs, and DTOs remain free of cycles, UI frameworks, persistence, and server/client runtimes.
 */
@AnalyzeClasses(packages = "catalyst.protocol", importOptions = ImportOption.DoNotIncludeTests.class)
public class GameProtocolArchitectureTest {

    @ArchTest
    static final ArchRule protocol_packages_must_be_free_of_cycles =
            slices().matching("catalyst.protocol.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule protocol_must_not_depend_on_runtimes_ui_or_persistence =
            noClasses().should().dependOnClassesThat().resideInAnyPackage(
                    "catalyst.server..",
                    "catalyst.operator..",
                    "catalyst.data..",
                    "catalyst.client..",
                    "catalyst.dat..",
                    "catalyst.sim..",
                    "org.lwjgl..",
                    "imgui..",
                    "io.fabric8..",
                    "java.sql..",
                    "javax.sql.."
            );
}
