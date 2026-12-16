package catalyst.dat.parser;

import catalyst.dat.model.Vec3f;

import java.util.HashMap;
import java.util.Map;

/**
 * Mutable accumulator for {@link ParticleGeneratorParser} sections.
 */
final class ParticleGenState {
    int billboardFlags;
    int renderStateFlags;
    String linkedDataId = "";
    int linkedDataType;
    Vec3f basePosition = new Vec3f(0.0f, 0.0f, 0.0f);
    Vec3f baseRotation = new Vec3f(0.0f, 0.0f, 0.0f);
    Vec3f baseScale = new Vec3f(1.0f, 1.0f, 1.0f);
    int maxLifeSpan;
    boolean hasInitialVelocity;
    boolean hasColor;
    int colorR = 128;
    int colorG = 128;
    int colorB = 128;
    int colorA = 128;
    int blendFuncByte = -1;
    int alphaOverride = -1;
    boolean hasSpecularParams;
    int specularR;
    int specularG;
    int specularB;
    int specularA;
    final Map<Integer, String> keyFrameByAlloc = new HashMap<>();
    String lifeAlphaKeyFrameId = "";
    String todRKeyFrameId = "";
    String todGKeyFrameId = "";
    String todBKeyFrameId = "";
    String todAKeyFrameId = "";
    boolean hasPointLightParams;
    float pointLightRange;
    float pointLightTheta;
    float pointLightRangeMultiplier = 1.0f;
    float pointLightThetaMultiplier = 1.0f;
    String todPointLightThetaKeyFrameId = "";
    float uvScrollU;
    float uvScrollV;
}
