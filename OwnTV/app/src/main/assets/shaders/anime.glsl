//!HOOK MAIN
//!BIND HOOKED
//!DESC Night TV Anime Line Art (experimental)

float getLuma(vec3 rgb) {
    return dot(rgb, vec3(0.299, 0.587, 0.114));
}

vec4 hook() {
    vec2 px = HOOKED_pt;
    vec3 c  = HOOKED_tex(HOOKED_pos).rgb;
    vec3 tl = HOOKED_tex(HOOKED_pos + vec2(-px.x, -px.y)).rgb;
    vec3 tc = HOOKED_tex(HOOKED_pos + vec2(  0.0, -px.y)).rgb;
    vec3 tr = HOOKED_tex(HOOKED_pos + vec2( px.x, -px.y)).rgb;
    vec3 ml = HOOKED_tex(HOOKED_pos + vec2(-px.x,   0.0)).rgb;
    vec3 mr = HOOKED_tex(HOOKED_pos + vec2( px.x,   0.0)).rgb;
    vec3 bl = HOOKED_tex(HOOKED_pos + vec2(-px.x,  px.y)).rgb;
    vec3 bc = HOOKED_tex(HOOKED_pos + vec2(  0.0,  px.y)).rgb;
    vec3 br = HOOKED_tex(HOOKED_pos + vec2( px.x,  px.y)).rgb;
    float gx = -getLuma(tl) - 2.0*getLuma(ml) - getLuma(bl) + getLuma(tr) + 2.0*getLuma(mr) + getLuma(br);
    float gy = -getLuma(tl) - 2.0*getLuma(tc) - getLuma(tr) + getLuma(bl) + 2.0*getLuma(bc) + getLuma(br);
    float edge = clamp(length(vec2(gx, gy)) * 1.5, 0.0, 1.0);
    vec3 minNeighbor = min(min(min(tc, bc), min(ml, mr)), c);
    vec3 blur = (tl + tc + tr + ml + c + mr + bl + bc + br) / 9.0;
    vec3 lineEnhanced = mix(c, minNeighbor, 0.45);
    vec3 finalColor = mix(blur, lineEnhanced, smoothstep(0.15, 0.55, edge));
    return vec4(clamp(finalColor, 0.0, 1.0), 1.0);
}
