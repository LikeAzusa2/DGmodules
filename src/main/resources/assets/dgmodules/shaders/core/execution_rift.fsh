#version 150

#moj_import <fog.glsl>

uniform float u_Time;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

in vec2 vRift;
in float vAlpha;
in float vDistance;

out vec4 fragColor;

// Stable hash in local UV space. No per-frame randomness: the star field is fixed to the
// geometry's UVs so it does not shimmer as the camera moves.
float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float valueNoise(vec2 p) {
    vec2 cell = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(cell);
    float b = hash21(cell + vec2(1.0, 0.0));
    float c = hash21(cell + vec2(0.0, 1.0));
    float d = hash21(cell + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

void main() {
    // u along the swipe (0..1), v across the rift (0..1, 0.5 = centre line).
    float u = vRift.x;
    float v = vRift.y;
    float across = abs(v - 0.5) * 2.0; // 0 at centre, 1 at the edge

    // Displaced-looking interior: warp the local UV with slow value noise for a subtle
    // plum/carmine detail. The warp is driven by stable UVs plus a very slow time drift so
    // it reads as a living surface without per-frame randomness.
    vec2 p = vec2(u * 5.0, (v - 0.5) * 6.0);
    vec2 warp = vec2(
        valueNoise(p * 0.9 + vec2(0.0, u_Time * 0.03)),
        valueNoise(p * 1.1 + vec2(4.7, -u_Time * 0.025))
    ) - 0.5;
    vec2 q = p + warp * 0.55;

    float grain = valueNoise(q * 2.6 + vec2(11.3, -3.1));
    float flow = 0.5 + 0.5 * sin(u_Time * 0.6 + q.x * 1.4 - q.y * 0.9 + grain * 4.0);

    // Near-black plum / carmine interior, kept genuinely dark so it covers the background.
    vec3 base = vec3(0.008, 0.002, 0.005) + vec3(0.022, 0.004, 0.011) * grain;
    vec3 vein = mix(vec3(0.10, 0.006, 0.014), vec3(0.30, 0.020, 0.040), flow);
    float veinMask = smoothstep(0.62, 0.94, valueNoise(q * 1.7 + vec2(2.0, 5.0)));
    vec3 color = mix(base, vein, veinMask * 0.45);

    // Tiny distinguishable dim star points, stable in local UV.
    vec2 starGrid = vec2(u * 26.0, (v - 0.5) * 20.0);
    vec2 starCell = floor(starGrid);
    float starSeed = hash21(starCell + vec2(7.1, 3.7));
    vec2 starPos = fract(starGrid) - 0.5;
    float starDot = 1.0 - smoothstep(0.03, 0.10, length(starPos));
    float star = starDot * step(0.90, starSeed);
    // Dim, cool-white stars that only appear away from the very edge.
    color += vec3(0.70, 0.66, 0.74) * star * (1.0 - smoothstep(0.55, 0.80, across)) * 0.85;

    // Sharp red-white edge along both borders of the rift.
    float edge = smoothstep(0.84, 0.97, across);
    float edgeHot = smoothstep(0.93, 1.0, across);
    vec3 edgeColor = mix(vec3(0.86, 0.07, 0.11), vec3(1.0, 0.92, 0.94), edgeHot);
    color = mix(color, edgeColor, edge);

    // Alpha profile: near opaque through the dark interior (so it covers the background),
    // rising to 1 at the rim, with a small smooth gate at the outer 3-4% and a fade toward the
    // advancing reveal tip so partial reveals do not end in a hard cut.
    float gate = 1.0 - smoothstep(0.96, 1.00, across);
    float tip = smoothstep(0.0, 0.04, u);
    float alpha = vAlpha * gate * tip * mix(0.98, 1.0, edge);

    // Fog only modulates the colour; the real alpha blend is what makes the dark core cover
    // bright backgrounds instead of additively smearing them.
    vec4 fogged = linear_fog(vec4(color, alpha), vDistance, FogStart, FogEnd, FogColor);
    fragColor = vec4(fogged.rgb, alpha);
}
