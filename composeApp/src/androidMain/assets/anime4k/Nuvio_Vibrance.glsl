//!DESC Nuvio-Vibrance
//!HOOK MAIN
//!BIND HOOKED
// Preset "Vibrance" do Lote 2, como nos presets de shader do MKCinema
// (GPL — crédito em NOTICE.md): saturação seletiva que empurra mais a
// cor apagada e quase nada a já saturada (pele não estoura).
// Implementação própria, escrita p/ este hook.
#define NUVIO_VIBRANCE_STRENGTH 0.45
vec4 hook() {
    vec4 center = HOOKED_texOff(vec2(0.0, 0.0));
    vec3 rgb = center.rgb;
    float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
    float mx = max(rgb.r, max(rgb.g, rgb.b));
    float mn = min(rgb.r, min(rgb.g, rgb.b));
    float saturation = mx - mn;
    float amount = NUVIO_VIBRANCE_STRENGTH * (1.0 - clamp(saturation * 2.0, 0.0, 1.0));
    vec3 boosted = mix(vec3(luma), rgb, 1.0 + amount);
    return vec4(clamp(boosted, 0.0, 1.0), center.a);
}
