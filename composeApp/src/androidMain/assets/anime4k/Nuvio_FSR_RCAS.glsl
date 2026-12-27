//!DESC Nuvio-FSR-RCAS
//!HOOK MAIN
//!BIND HOOKED
// Preset "FSR" do Lote 2: nitidez adaptativa no espírito do RCAS (a
// metade de sharpening do AMD FidelityFX Super Resolution), como nos
// presets de shader do MKCinema (GPL — crédito em NOTICE.md). Não é o
// upscale EASU do FSR: o ganho cai onde o contraste local já é alto
// (borda forte não ganha halo) e sobe no detalhe fino de baixo contraste.
// Implementação própria, escrita p/ este hook.
#define NUVIO_RCAS_STRENGTH 0.55
float nuvio_rcas_luma(vec3 rgb) { return dot(rgb, vec3(0.2126, 0.7152, 0.0722)); }
vec4 hook() {
    vec4 center = HOOKED_texOff(vec2(0.0, 0.0));
    float c = nuvio_rcas_luma(center.rgb);
    float n = nuvio_rcas_luma(HOOKED_texOff(vec2(0.0, -1.0)).rgb);
    float s = nuvio_rcas_luma(HOOKED_texOff(vec2(0.0, 1.0)).rgb);
    float w = nuvio_rcas_luma(HOOKED_texOff(vec2(-1.0, 0.0)).rgb);
    float e = nuvio_rcas_luma(HOOKED_texOff(vec2(1.0, 0.0)).rgb);
    float lo = min(c, min(min(n, s), min(w, e)));
    float hi = max(c, max(max(n, s), max(w, e)));
    float range = hi - lo;
    // Detalhe = centro menos a média dos vizinhos; ganho adaptativo
    // limitado pela folga até o teto/piso local (sem overshoot).
    float detail = c - 0.25 * (n + s + w + e);
    float headroom = min(hi - c, c - lo);
    float gain = NUVIO_RCAS_STRENGTH * clamp(1.0 - range * 3.0, 0.15, 1.0);
    float sharpened = c + clamp(gain * detail, -headroom - 0.35 * range, headroom + 0.35 * range);
    return vec4(clamp(center.rgb + (sharpened - c), 0.0, 1.0), center.a);
}
