#version 150

#moj_import <fog.glsl>

uniform float FogStart;
uniform float FogEnd;

in vec2 vRift;
in vec4 vColor;
in float vDistance;

out vec4 fragColor;

void main() {
    float across = clamp(abs(vRift.y - 0.5) * 2.0, 0.0, 1.0);
    float softEdge = 1.0 - across * across;
    // The start stays fainter than the advancing tip; the revealed span never retracts.
    float along = mix(0.65, 1.0, clamp(vRift.x, 0.0, 1.0));
    float alpha = vColor.a * softEdge * softEdge * along;
    fragColor = vec4(vColor.rgb, alpha) * linear_fog_fade(vDistance, FogStart, FogEnd);
}
