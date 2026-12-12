//!HOOK MAIN
//!BIND HOOKED
//!DESC Night TV Cinema Adaptive Sharpen (experimental)

vec4 hook() {
    vec2 px = HOOKED_pt;
    vec3 c  = HOOKED_tex(HOOKED_pos).rgb;
    vec3 tc = HOOKED_tex(HOOKED_pos + vec2(  0.0, -px.y)).rgb;
    vec3 bc = HOOKED_tex(HOOKED_pos + vec2(  0.0,  px.y)).rgb;
    vec3 ml = HOOKED_tex(HOOKED_pos + vec2(-px.x,   0.0)).rgb;
    vec3 mr = HOOKED_tex(HOOKED_pos + vec2( px.x,   0.0)).rgb;
    vec3 mn = min(min(min(tc, bc), min(ml, mr)), c);
    vec3 mx = max(max(max(tc, bc), max(ml, mr)), c);
    vec3 amp = clamp(min(mn, 1.0 - mx) / max(mx, vec3(0.001)), 0.0, 1.0);
    float w = -0.125 - 0.375 * sqrt(clamp(dot(amp, vec3(0.333)), 0.0, 1.0));
    vec3 sharp = (c + (tc + bc + ml + mr) * w) / (1.0 + 4.0 * w);
    return vec4(clamp(mix(c, sharp, 0.75), 0.0, 1.0), 1.0);
}
