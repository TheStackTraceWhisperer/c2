package catalyst.client.engine.scene;

import catalyst.dat.model.Quat4f;
import catalyst.dat.model.SkeletonJoint;
import catalyst.dat.model.SkeletonResource;
import catalyst.dat.model.Vec3f;
import catalyst.client.engine.character.CharacterInstance;
import catalyst.client.engine.character.LoadedCharacter;
import org.joml.Vector3f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SceneActorTest {

    private static CharacterInstance createTrackedInstance(AtomicInteger closeCounter) {
        SkeletonResource skeleton = new SkeletonResource(
                "skel", "S29_Skeleton", 0, 0x40, 0x30,
                0, 0, 1, 0, 0, 0,
                List.of(new SkeletonJoint(0, 255, new Quat4f(0, 0, 0, 1), new Vec3f(0, 0, 0))),
                List.of(),
                List.of()
        );
        LoadedCharacter character = new LoadedCharacter(
                skeleton,
                List.of(),
                Map.of(),
                List.of(),
                List.of(),
                0.5f,
                1.0f,
                new Vector3f(),
                Map.of(),
                1.0f
        );
        return new CharacterInstance(
                character,
                List.of(),
                null,
                false,
                closeCounter::incrementAndGet
        );
    }

    @Test
    @DisplayName("replaceVisualModel closes previous AuthenticCharacterInstance cleanly without leaking refs")
    void testReplaceVisualModelClosesPreviousInstance() {
        SceneActor actor = new SceneActor(1L, "Hero", SceneActor.ActorType.PLAYER);
        AtomicInteger closesA = new AtomicInteger();
        AtomicInteger closesB = new AtomicInteger();

        CharacterInstance instanceA = createTrackedInstance(closesA);
        CharacterInstance instanceB = createTrackedInstance(closesB);

        actor.replaceVisualModel(instanceA);
        assertSame(instanceA, actor.getVisualModel());
        assertEquals(0, closesA.get());

        // Replacing with the exact same instance must be a no-op (must NOT close it)
        actor.replaceVisualModel(instanceA);
        assertSame(instanceA, actor.getVisualModel());
        assertEquals(0, closesA.get());

        // Replacing with a new instance closes the old one exactly once
        actor.replaceVisualModel(instanceB);
        assertSame(instanceB, actor.getVisualModel());
        assertEquals(1, closesA.get());
        assertEquals(0, closesB.get());

        // setVisualModel also delegates to replaceVisualModel so legacy callers never leak
        AtomicInteger closesC = new AtomicInteger();
        CharacterInstance instanceC = createTrackedInstance(closesC);
        actor.setVisualModel(instanceC);
        assertSame(instanceC, actor.getVisualModel());
        assertEquals(1, closesB.get());
        assertEquals(0, closesC.get());

        // unloadVisualModel closes active instance and clears visualModel idempotently
        actor.unloadVisualModel();
        assertNull(actor.getVisualModel());
        assertEquals(1, closesC.get());

        actor.unloadVisualModel();
        assertEquals(1, closesC.get());
        actor.close();
        assertEquals(1, closesC.get());
    }
}
