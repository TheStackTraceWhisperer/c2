package catalyst.data;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Enforces strict minimality of {@code mmo-data} ({@code catalyst.data.*}): contains only shared
 * {@code world} and {@code zoneinstance} infra types with zero cycles or server/operator coupling.
 */
@AnalyzeClasses(packages = "catalyst.data", importOptions = ImportOption.DoNotIncludeTests.class)
public class MmoDataArchitectureTest {

    @ArchTest
    static final ArchRule data_packages_must_be_free_of_cycles =
            slices().matching("catalyst.data.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule data_must_only_contain_shared_world_and_zoneinstance_packages =
            classes().should().resideInAnyPackage(
                    "catalyst.data.world",
                    "catalyst.data.zoneinstance"
            );

    @ArchTest
    static final ArchRule data_must_not_depend_on_server_operator_protocol_or_client =
            noClasses().should().dependOnClassesThat().resideInAnyPackage(
                    "catalyst.server..",
                    "catalyst.operator..",
                    "catalyst.client..",
                    "catalyst.protocol..",
                    "catalyst.dat..",
                    "catalyst.sim..",
                    "io.netty..",
                    "io.fabric8..",
                    "org.flywaydb..",
                    "org.lwjgl..",
                    "imgui.."
            );
}
