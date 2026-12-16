package catalyst.client.sdk;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Enforces layer boundaries for {@code client-sdk}, keeping transport, state, prediction,
 * and session stepping independent of desktop/engine rendering stacks and server internals.
 */
@AnalyzeClasses(packages = "catalyst.client.sdk", importOptions = ImportOption.DoNotIncludeTests.class)
public class ClientSdkArchitectureTest {

    @ArchTest
    static final ArchRule client_sdk_packages_must_be_free_of_cycles =
            slices().matching("catalyst.client.sdk.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule client_sdk_must_not_depend_on_desktop_engine_or_dat_codecs =
            noClasses().should().dependOnClassesThat().resideInAnyPackage(
                    "catalyst.client.desktop..",
                    "catalyst.client.engine..",
                    "org.lwjgl..",
                    "imgui..",
                    "catalyst.dat.."
            );

    @ArchTest
    static final ArchRule client_sdk_must_not_depend_on_server_runtime =
            noClasses().should().dependOnClassesThat().resideInAnyPackage(
                    "catalyst.server..",
                    "catalyst.operator..",
                    "catalyst.data.."
            );
}
