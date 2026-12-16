package catalyst.client.engine;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * Enforces strict isolation of {@code catalyst.client.engine}:
 * no coupling to {@code client-desktop}, {@code client-sdk}, server runtime internals,
 * Netty transport, or wire serialization/DTO packets, plus package-cycle freedom.
 */
@AnalyzeClasses(
        packages = "catalyst.client.engine",
        importOptions = ImportOption.DoNotIncludeTests.class
)
public class ClientEngineArchitectureTest {

    @ArchTest
    static final ArchRule client_engine_must_not_depend_on_desktop_sdk_or_server =
            noClasses().should().dependOnClassesThat().resideInAnyPackage(
                    "catalyst.client.desktop..",
                    "catalyst.client.sdk..",
                    "catalyst.server..",
                    "catalyst.operator..",
                    "catalyst.data..",
                    "io.netty.."
            );

    @ArchTest
    static final ArchRule client_engine_must_not_depend_on_wire_packets_or_serialization =
            noClasses().should().dependOnClassesThat().resideInAnyPackage(
                    "catalyst.protocol..",
                    "org.apache.fory.."
            );

    @ArchTest
    static final ArchRule client_engine_packages_must_be_free_of_cycles =
            SlicesRuleDefinition.slices().matching("catalyst.client.engine.(**)").should().beFreeOfCycles();
}
