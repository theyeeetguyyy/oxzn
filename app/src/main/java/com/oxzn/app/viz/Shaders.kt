package com.oxzn.app.viz

/**
 * AGSL (Android 13+) fragment programs. Every one shares the same uniforms
 * so the engine can drive them all the same way. All original code.
 */
object Shaders {
    private const val HEAD = """
uniform float2 iRes;
uniform float iTime;
uniform float bass; uniform float mid; uniform float high; uniform float level; uniform float beat; uniform float energy;
uniform float4 bA; uniform float4 bB;
uniform float3 cA; uniform float3 cB; uniform float3 cC;
uniform float k1; uniform float k2; uniform float k3; uniform float sym;
uniform float calm;
uniform float sub; uniform float lowmid; uniform float himid; uniform float air;
uniform float kickI; uniform float snareI; uniform float hatI; uniform float phase;
uniform shader cover; uniform float2 coverRes;

float hash(float2 p) { p = fract(p * float2(123.34, 456.21)); p += dot(p, p + 45.32); return fract(p.x * p.y); }
float noise(float2 p) {
    float2 i = floor(p); float2 f = fract(p);
    float a = hash(i); float b = hash(i + float2(1.0, 0.0)); float c = hash(i + float2(0.0, 1.0)); float d = hash(i + float2(1.0, 1.0));
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}
float fbm(float2 p) { float v = 0.0; float a = 0.5; for (int i = 0; i < 5; i++) { v += a * noise(p); p = p * 2.03 + float2(1.7, 9.2); a *= 0.5; } return v; }
float3 pal(float t) { t = fract(t); float3 c = mix(cA, cC, smoothstep(0.0, 0.5, t)); return mix(c, cB, smoothstep(0.5, 1.0, t)); }
float2x2 rot(float a) { float c = cos(a); float s = sin(a); return float2x2(c, -s, s, c); }
float2 uvc0(float2 fc) { return (fc - 0.5 * iRes) / min(iRes.x, iRes.y); }
// every engine gets the same body language: the kick punches the camera in,
// the sub-bass bends space a little
float2 uvc(float2 fc) {
    float2 uv = uvc0(fc);
    float c = 1.0 - 0.6 * calm;
    uv *= 1.0 - kickI * 0.07 * c;
    uv += (float2(sin(uv.y * 7.0 + iTime * 2.0), cos(uv.x * 6.0 - iTime * 1.7))) * sub * 0.015 * c;
    return uv;
}
float2 mir(float2 p) { return abs(fract(p * 0.5 + 0.5) * 2.0 - 1.0) - 0.5; }
half4 coverAt(float2 uv) { return cover.eval((uv + 0.5) * coverRes); }
float band(float x) {
    float i = floor(clamp(x, 0.0, 0.999) * 8.0);
    return i < 1.0 ? bA.x : i < 2.0 ? bA.y : i < 3.0 ? bA.z : i < 4.0 ? bA.w : i < 5.0 ? bB.x : i < 6.0 ? bB.y : i < 7.0 ? bB.z : bB.w;
}
float kick() { return beat * (1.0 - 0.75 * calm); }
// final pass shared by every engine: each part of the music owns a different layer
float3 post(float3 col, float2 fc) {
    float2 uv = fc / iRes;
    float c = 1.0 - 0.7 * calm;
    // low-mids and mids steer colour: the palette rotates as the chords move
    col = mix(col, col.gbr, clamp(lowmid * 0.45 - 0.12, 0.0, 0.3) * c);
    col = mix(col, col * (cA * 1.3 + 0.2), clamp(mid * 0.35, 0.0, 0.25));
    // snare: a band of rows tears into the negative for a split second
    float row = floor(uv.y * 26.0);
    float tear = step(0.8, hash(float2(row, floor(iTime * 24.0)))) * snareI * c;
    col = mix(col, cC - col * 0.7, tear * 0.6);
    // hats: sparkles, more of them the busier the top end is
    float sp = step(1.0 - (hatI * 0.014 + himid * 0.002) * c, hash(floor(fc * 0.5) + fract(iTime * 7.0) * 91.0));
    col += cC * sp * 1.5;
    // air: film grain
    col += (hash(fc + fract(iTime) * 13.0) - 0.5) * (0.03 + air * 0.09);
    // kick: vignette that breathes open on each hit
    float v = length(uv - 0.5);
    col *= 1.0 + kickI * 0.3 * c - v * v * (0.7 - kickI * 0.35 * c);
    return col;
}
"""

    private val BODY = mapOf(
        Base.PLASMA to """
half4 main(float2 fc) {
    float2 uv = uvc(fc) * (1.4 + k2 * 1.5);
    float t = iTime * 0.15 * (1.0 + mid);
    float2 q = float2(fbm(uv + t), fbm(uv + float2(5.2, 1.3) - t));
    float w = 2.0 + k1 * 3.0;
    float2 r = float2(fbm(uv + w * q + float2(1.7, 9.2) + 0.3 * t), fbm(uv + w * q + float2(8.3, 2.8) - 0.2 * t));
    float f = fbm(uv + (2.5 + bass * 3.0) * r);
    float3 col = pal(f * 1.4 + k3 + 0.2 * t) * (0.55 + 0.9 * f);
    col += cA * kick() * 0.3;
    return half4(post(col, fc), 1.0);
}""",
        Base.KALEIDO to """
half4 main(float2 fc) {
    float2 uv = uvc(fc);
    uv = rot(iTime * 0.05 * (k1 - 0.5)) * uv;
    float r = length(uv); float a = atan(uv.y, uv.x);
    float seg = 6.28318 / sym; a = mod(a, seg); a = abs(a - seg * 0.5);
    float z = 0.3 / (r + 0.05) + iTime * (0.4 + bass * 1.4);
    float w = sin(z * (2.0 + k2 * 6.0) + a * 8.0 + iTime) * 0.5 + 0.5;
    float g = fbm(float2(a * 3.0, z) + k1 * 9.0);
    float3 col = pal(z * 0.08 + g * 0.6 + k3) * (0.3 + w * 0.9);
    col *= smoothstep(0.0, 0.22, r);
    col += cC * pow(w, 8.0) * high * 1.5;
    col += cA * kick() * 0.35 * smoothstep(0.45, 0.0, r);
    return half4(post(col, fc), 1.0);
}""",
        Base.CKALEIDO to """
half4 main(float2 fc) {
    float2 uv = uvc(fc);
    uv = rot(iTime * 0.12 * (k2 - 0.4) + kick() * 0.15) * uv;
    float r = length(uv) * (0.7 + k1 * 0.9);
    float a = atan(uv.y, uv.x); float seg = 6.28318 / sym; a = mod(a, seg); a = abs(a - seg * 0.5);
    float2 p = float2(cos(a), sin(a)) * r * (1.0 - bass * 0.25) + float2(iTime * 0.02, 0.0);
    float3 col = coverAt(mir(p)).rgb;
    col = mix(col, col * cA * 1.7, 0.15 + 0.3 * mid);
    col *= 0.8 + 0.5 * level;
    col += cC * kick() * 0.15;
    return half4(post(col, fc), 1.0);
}""",
        Base.CLIQUID to """
half4 main(float2 fc) {
    float2 uv = uvc(fc) * 0.95;
    float s = 2.0 + k2 * 4.0;
    float2 d = float2(fbm(uv * s + iTime * 0.2), fbm(uv * s - iTime * 0.17 + 3.1)) - 0.5;
    float rip = sin(length(uv) * 30.0 - iTime * 6.0) * bass * 0.03;
    float2 p = uv + d * (0.1 + k1 * 0.25) * (0.5 + mid) + normalize(uv + 0.0001) * rip;
    float3 col = coverAt(mir(p)).rgb;
    float drip = fbm(float2(uv.x * 22.0, iTime * 0.5)) * 0.2 * (0.3 + high);
    col = mix(col, coverAt(mir(p + float2(0.0, -drip))).rgb, 0.55);
    col = mix(col, pal(d.x + iTime * 0.05), 0.12 * k3);
    return half4(post(col, fc), 1.0);
}""",
        Base.CGLITCH to """
half4 main(float2 fc) {
    float2 uv = fc / iRes; float t = floor(iTime * (6.0 + k2 * 8.0));
    float blocks = 6.0 + k1 * 30.0;
    float2 b = floor(uv * float2(blocks * 0.5, blocks)); float h = hash(b + t);
    float g = step(1.0 - (0.06 + kick() * 0.45 + high * 0.2) * (0.5 + k2), h);
    float2 p = uv; p.x += (h - 0.5) * 0.3 * g;
    float lineJ = step(0.975, hash(float2(floor(uv.y * 240.0), t))); p.x += lineJ * 0.05;
    float asp = iRes.x / iRes.y;
    float2 cuv = (p - 0.5) * float2(min(asp, 1.0), min(1.0 / asp, 1.0)) * 1.1;
    float sp = 0.006 + bass * 0.025;
    float3 col = float3(coverAt(mir(cuv + float2(sp, 0.0))).r, coverAt(mir(cuv)).g, coverAt(mir(cuv - float2(sp, 0.0))).b);
    col *= 0.88 + 0.12 * sin(fc.y * 3.14159);
    col = mix(col, cA, g * 0.3);
    if (k3 > 0.5) { float sortv = step(0.55, dot(col, float3(0.33))); col = mix(col, coverAt(mir(float2(cuv.x, cuv.y - fract(uv.x * 7.0 + iTime * 0.1) * 0.3 * sortv))).rgb, sortv * 0.8); }
    return half4(post(col, fc), 1.0);
}""",
        Base.CSWIRL to """
half4 main(float2 fc) {
    float2 uv = uvc(fc); float r = length(uv);
    float a = (2.0 + k1 * 5.0) * (0.6 + mid) * exp(-r * 3.0) * sin(iTime * 0.4 * (0.5 + k2));
    float2 p = rot(a) * uv;
    p *= 1.0 - bass * 0.25 * exp(-r * 4.0);
    float3 col = coverAt(mir(p * (0.9 + k3 * 0.6))).rgb;
    col = mix(col, pal(r + iTime * 0.1), 0.15);
    return half4(post(col, fc), 1.0);
}""",
        Base.HALFTONE to """
half4 main(float2 fc) {
    float2 uv = uvc(fc);
    float cell = (0.011 + k1 * 0.022) * (1.0 + bass * 0.35);
    float2 g = (floor(uv / cell) + 0.5) * cell;
    float l = dot(coverAt(mir(g * 0.95)).rgb, float3(0.299, 0.587, 0.114));
    float d = length(uv - g) / cell;
    float dot1 = smoothstep(0.52, 0.42, d / (sqrt(1.0 - l) + 0.05));
    float2 off = float2(k2 * 0.012 + high * 0.012, k2 * 0.007);
    float2 g2 = (floor((uv + off) / cell) + 0.5) * cell;
    float l2 = dot(coverAt(mir(g2 * 0.95)).rgb, float3(0.299, 0.587, 0.114));
    float d2 = length(uv + off - g2) / cell;
    float dot2 = smoothstep(0.52, 0.42, d2 / (sqrt(l2) + 0.05));
    float3 col = cC;
    col = mix(col, cB, dot1);
    col = mix(col, cA, dot2 * (0.55 + 0.3 * k3));
    col += float3(hash(floor(fc * 0.5) + floor(iTime * 10.0))) * 0.05;
    return half4(post(col, fc), 1.0);
}""",
        Base.DROSTE to """
half4 main(float2 fc) {
    float2 uv = uvc(fc); float r = length(uv) + 0.0001; float a = atan(uv.y, uv.x);
    float scale = log(3.0 + k3 * 3.0);
    float lr = log(r) - iTime * 0.25 * (0.4 + k2) * (1.0 + bass);
    float s = lr + a * k1 * scale / 6.28318;
    float m = mod(s, scale);
    float rr = exp(m);
    float2 p = float2(cos(a), sin(a)) * rr * 0.2;
    float3 col = coverAt(mir(p)).rgb;
    col *= 0.65 + 0.5 * smoothstep(0.0, 0.35, m / scale);
    col += cA * kick() * 0.2 * (1.0 - m / scale);
    return half4(post(col, fc), 1.0);
}""",
        Base.VORONOI to """
half4 main(float2 fc) {
    float2 uv = uvc(fc) * (3.0 + k1 * 5.0);
    float2 i = floor(uv); float2 f = fract(uv);
    float md = 8.0; float md2 = 8.0; float id = 0.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            float2 g = float2(float(x), float(y));
            float2 o = float2(hash(i + g), hash(i + g + 7.7));
            o = 0.5 + 0.45 * sin(iTime * (0.5 + mid) + 6.28 * o);
            float d = length(g + o - f);
            if (d < md) { md2 = md; md = d; id = hash(i + g); } else if (d < md2) { md2 = d; }
        }
    }
    float edge = md2 - md;
    float glow = smoothstep(0.06 + k2 * 0.12, 0.0, edge);
    float3 col = pal(id + iTime * 0.05 + k3) * (0.2 + 0.8 * band(id));
    col = mix(col, cC, glow * (0.5 + high));
    col += cA * kick() * 0.25 * step(0.75, id);
    return half4(post(col, fc), 1.0);
}""",
        Base.MOIRE to """
half4 main(float2 fc) {
    float2 uv = uvc(fc); float t = iTime * 0.3 * (0.4 + k2);
    float2 c1 = float2(sin(t) * 0.3, cos(t * 1.3) * 0.2);
    float2 c2 = float2(cos(t * 0.7) * 0.3, sin(t * 0.9) * 0.25) * (1.0 + bass);
    float f = 40.0 + k1 * 70.0;
    float v = sin(length(uv - c1) * f) * sin(length(uv - c2) * f + mid * 4.0);
    float v2 = sin((uv.y + 0.08 * sin(uv.x * 6.0 + t * 3.0) * (1.0 + bass * 2.0)) * f);
    v = mix(v, v2, step(0.5, k3));
    float m = smoothstep(-0.06, 0.06, v);
    float3 col = mix(cB * 0.35, cC, m);
    col = mix(col, cA, step(0.985, abs(v)) * (0.3 + high));
    return half4(post(col, fc), 1.0);
}""",
        Base.GYROID to """
half4 main(float2 fc) {
    float2 uv = uvc(fc);
    float3 ro = float3(0.0, 0.0, iTime * (0.5 + bass * 1.5));
    float3 rd = normalize(float3(uv, 1.0));
    rd.xy = rot(iTime * 0.1 + k3) * rd.xy;
    float tt = 0.0; float acc = 0.0;
    float s = 2.0 + k1 * 3.0;
    for (int i = 0; i < 44; i++) {
        float3 p = ro + rd * tt;
        float d = abs(dot(sin(p * s), cos(p.zxy * s))) / s - 0.03 * (1.0 + mid);
        acc += 0.02 / (0.02 + abs(d));
        if (d < 0.001 || tt > 8.0) break;
        tt += max(d * 0.8, 0.012);
    }
    float3 col = pal(tt * 0.12 + k2) * (1.0 / (1.0 + tt * tt * 0.07));
    col += cA * acc * 0.01 * (0.4 + high);
    col += cC * kick() * 0.12;
    return half4(post(col, fc), 1.0);
}""",
        Base.JULIA to """
half4 main(float2 fc) {
    float2 z = uvc(fc) * (2.6 - k2 * 1.2);
    z = rot(iTime * 0.05) * z;
    float2 c = float2(-0.8 + 0.2 * sin(iTime * 0.13 + k1 * 6.0) + bass * 0.05, 0.156 + 0.1 * cos(iTime * 0.11 + k1 * 3.0) + mid * 0.05);
    float it = 0.0;
    for (int i = 0; i < 64; i++) {
        z = float2(z.x * z.x - z.y * z.y, 2.0 * z.x * z.y) + c;
        if (dot(z, z) > 16.0) break;
        it += 1.0;
    }
    float n = (it - log2(log2(dot(z, z) + 1.0) + 1.0)) / 64.0;
    float3 col = pal(n * 3.0 + iTime * 0.05 + k3) * smoothstep(0.0, 0.12, n);
    col = mix(col, cB * 0.6, step(63.0, it));
    return half4(post(col, fc), 1.0);
}""",
        Base.TRUCHET to """
half4 main(float2 fc) {
    float2 uv = uvc(fc) * (5.0 + k1 * 9.0) + float2(iTime * 0.3, iTime * 0.2);
    float2 id = floor(uv); float2 f = fract(uv) - 0.5;
    float h = hash(id); if (h > 0.5) f.x = -f.x;
    float2 q = f - sign(f.x + f.y + 0.0001) * 0.5;
    float dd = abs(length(q) - 0.5);
    float w = 0.05 + k2 * 0.08 + bass * 0.09;
    float line = smoothstep(w, w - 0.025, dd);
    float3 col = mix(cB * 0.45, pal(h + iTime * 0.1 + k3), line);
    col += cC * line * high * 0.6;
    return half4(post(col, fc), 1.0);
}""",
        Base.METABALLS to """
half4 main(float2 fc) {
    float2 uv = uvc(fc); float v = 0.0;
    for (int i = 0; i < 6; i++) {
        float fi = float(i);
        float2 c = float2(sin(iTime * (0.4 + fi * 0.13) + fi * 2.0), cos(iTime * (0.3 + fi * 0.17) + fi)) * 0.33 * (1.0 + band(fi / 6.0) * 0.7);
        v += (0.018 + 0.012 * k1) / dot(uv - c, uv - c);
    }
    float th = 1.0 + k2 * 2.0;
    float m = smoothstep(th, th + 0.25, v);
    float rim = smoothstep(th - 0.15, th, v) - m;
    float3 col = mix(cB * 0.3, pal(v * 0.08 + iTime * 0.05 + k3), m);
    col += cC * rim * 1.6;
    return half4(post(col, fc), 1.0);
}""",
        Base.STARS to """
half4 main(float2 fc) {
    float2 uv = uvc(fc); float3 col = cB * 0.15;
    float sp = iTime * (0.25 + bass * 1.6) * (0.6 + k2);
    for (int l = 0; l < 5; l++) {
        float fl = float(l);
        float depth = fract(fl * 0.2 + sp * 0.2);
        float scale = mix(22.0, 0.6, depth);
        float fade = depth * smoothstep(1.0, 0.85, depth);
        float2 p = rot(fl + iTime * 0.02 * k3) * uv * scale + fl * 17.3;
        float2 id = floor(p); float2 f = fract(p) - 0.5; float h = hash(id);
        float2 o = float2(h - 0.5, fract(h * 34.0) - 0.5) * 0.7;
        float d = length(f - o);
        col += pal(h + fl * 0.2) * (0.015 + k1 * 0.02) / max(d, 0.002) * step(0.55, h) * fade;
    }
    col += cA * kick() * 0.12;
    return half4(post(col, fc), 1.0);
}""",
        Base.AURORA to """
half4 main(float2 fc) {
    float2 uv = fc / iRes; uv.y = 1.0 - uv.y;
    float3 col = cB * 0.2;
    for (int i = 0; i < 5; i++) {
        float fi = float(i);
        float y = 0.35 + 0.1 * fi + 0.08 * sin(uv.x * (3.0 + fi) + iTime * (0.3 + 0.1 * fi)) + 0.06 * fbm(float2(uv.x * 4.0 + fi, iTime * 0.2));
        float d = uv.y - y;
        float a = exp(-abs(d) * (16.0 - k1 * 8.0)) * (0.35 + band(fi / 5.0) * 1.2);
        col += pal(fi * 0.2 + k2 + uv.x * 0.3) * a * smoothstep(-0.25, 0.25, -d);
    }
    col += float3(step(0.997, hash(floor(fc * 0.5)))) * (0.4 + high);
    return half4(post(col, fc), 1.0);
}""",
        Base.HEX to """
half4 main(float2 fc) {
    float2 uv = uvc(fc) * (5.0 + k1 * 7.0);
    float2 r = float2(1.0, 1.732); float2 h = r * 0.5;
    float2 a = mod(uv, r) - h; float2 b = mod(uv - h, r) - h;
    float2 g = dot(a, a) < dot(b, b) ? a : b;
    float2 id = uv - g;
    float d = max(abs(g.x) * 0.866 + abs(g.y) * 0.5, abs(g.y));
    float k = band(fract(hash(id) * 3.0));
    float pulse = sin(length(id) * 0.6 - iTime * (2.0 + bass * 4.0)) * 0.5 + 0.5;
    float edge = smoothstep(0.5, 0.44, d);
    float3 col = mix(cB * 0.3, pal(hash(id) + iTime * 0.05 + k2), edge * (0.2 + k * pulse * 1.3));
    col += cC * smoothstep(0.46, 0.5, d) * 0.5;
    return half4(post(col, fc), 1.0);
}""",
        Base.RASTER to """
half4 main(float2 fc) {
    float2 uv = fc / iRes; float3 col = cB * 0.2;
    if (k1 < 0.33) {
        for (int i = 0; i < 7; i++) {
            float fi = float(i);
            float y = 0.5 + 0.38 * sin(iTime * (0.7 + fi * 0.11) + fi * 1.1);
            float d = abs(uv.y - y);
            col += pal(fi / 7.0 + k2) * smoothstep(0.035 + band(fi / 7.0) * 0.05, 0.0, d);
        }
        col *= 0.8 + 0.2 * sin(fc.y * 2.0);
    } else if (k1 < 0.66) {
        float x = uv.x; float b = band(abs(x - 0.5) * 2.0);
        float y = 1.0 - uv.y;
        col += pal(x + k2) * smoothstep(b, b - 0.02, abs(y - 0.5) * 2.0);
        col += pal(x + k2) * 0.3 * smoothstep(b + 0.2, b, abs(y - 0.5) * 2.0);
        col *= 0.75 + 0.25 * sin(fc.y * 2.2);
    } else {
        float2 p = uvc(fc);
        col = mix(cA * 0.55, cB, smoothstep(-0.1, 0.5, -p.y));
        float2 sc = p - float2(0.0, -0.12);
        float sun = smoothstep(0.24, 0.23, length(sc)) * step(0.0, sin((-p.y + iTime * 0.05) * 80.0) + (-p.y + 0.12) * 14.0);
        col = mix(col, cC, sun * (0.8 + bass * 0.4));
        if (p.y > 0.02) {
            float z = 0.4 / (p.y + 0.01);
            float2 gg = float2(p.x * z, z + iTime * (1.0 + bass * 3.0));
            float2 gl = abs(fract(gg) - 0.5);
            float line = smoothstep(0.03 * z, 0.0, min(gl.x, gl.y));
            col = mix(cB * 0.25, cA, line * smoothstep(9.0, 0.0, z));
        }
    }
    return half4(post(col, fc), 1.0);
}""",
        Base.CHLADNI to """
half4 main(float2 fc) {
    float2 uv = uvc(fc) * 2.0;
    float n = 2.0 + floor(k1 * 6.0) + floor(bass * 3.0);
    float m = 3.0 + floor(k2 * 6.0);
    float v = cos(n * 3.14159 * uv.x) * cos(m * 3.14159 * uv.y) - cos(m * 3.14159 * uv.x) * cos(n * 3.14159 * uv.y);
    v *= 0.8 + 0.4 * sin(iTime * 0.5);
    float line = smoothstep(0.07 + high * 0.12, 0.0, abs(v));
    float grain = step(0.45, hash(floor(fc * 0.7) + floor(iTime * 12.0)));
    float3 col = mix(cB * 0.25, cC, line * (0.5 + 0.5 * grain));
    col = mix(col, cA, line * kick() * 0.6);
    return half4(post(col, fc), 1.0);
}""",
        Base.QUASI to """
half4 main(float2 fc) {
    float2 uv = uvc(fc) * (28.0 + k2 * 40.0);
    float N = 5.0 + floor(k1 * 4.0);
    float v = 0.0;
    for (int i = 0; i < 9; i++) {
        float fi = float(i);
        if (fi >= N) break;
        float a = fi * 3.14159 / N;
        v += cos(dot(uv, float2(cos(a), sin(a))) + iTime * (1.0 + mid * 2.0));
    }
    v /= N;
    float3 col = pal(v * 0.5 + 0.5 + iTime * 0.03 + k3) * (0.45 + 0.55 * v);
    col += cC * smoothstep(0.85, 1.0, v) * (0.3 + high);
    return half4(post(col, fc), 1.0);
}""",
    )

    fun src(b: Base): String? = BODY[b]?.let { HEAD + it }
}
