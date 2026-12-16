package catalyst.domain;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Enforces purity of {@code game-domain} ({@code catalyst.domain.*}): pure vocabulary types
 * without Netty, Fory, JDBC, OpenGL, ImGui, Kubernetes, protocol DTOs, or runtime modules.
 */
@AnalyzeClasses(packages = "catalyst.domain", importOptions = ImportOption.DoNotIncludeTests.class)
public class GameDomainArchitectureTest {

    @ArchTest
    static final ArchRule domain_packages_must_be_free_of_cycles =
            slices().matching("catalyst.domain.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule domain_must_not_depend_on_protocol_infrastructure_or_runtimes =
            noClasses().should().dependOnClassesThat().resideInAnyPackage(
                    "io.netty..",
                    "org.apache.fory..",
                    "java.sql..",
                    "javax.sql..",
                    "org.lwjgl..",
                    "imgui..",
                    "io.fabric8..",
                    "catalyst.protocol..",
                    "catalyst.server..",
                    "catalyst.operator..",
                    "catalyst.data..",
                    "catalyst.client..",
                    "catalyst.dat..",
                    "catalyst.sim.."
            );
}
