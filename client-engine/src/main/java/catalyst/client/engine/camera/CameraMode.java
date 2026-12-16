package catalyst.client.engine.camera;

/**
 * SceneCamera operational modes supported by the unified engine SceneCamera.
 */
public enum CameraMode {
    /**
     * Third-person gameplay camera orbiting the active player/target entity.
     */
    THIRD_PERSON,

    /**
     * First-person gameplay camera positioned at the local player's head attach height.
     */
    FIRST_PERSON,

    /**
     * Combat/interaction lock-on camera framing the midpoint between player and target.
     */
    LOCK_ON,

    /**
     * Directed in-game cutscene camera with explicitly scripted eye, target, roll, and FOV.
     */
    CUTSCENE,

    /**
     * Free developer inspection orbit camera around arbitrary focal points.
     */
    FREE_ORBIT
}
