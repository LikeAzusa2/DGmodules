#version 150

#moj_import <fog.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;

out vec2 vRift;
out float vAlpha;
out float vDistance;

void main() {
    vRift = UV0;
    // Per-vertex alpha from Java: base opacity (~.95 core, 1 at the edge) times the lifecycle
    // fade. The fragment shader multiplies it into its own local profile.
    vAlpha = Color.a;
    vDistance = fog_distance(Position, FogShape);
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
