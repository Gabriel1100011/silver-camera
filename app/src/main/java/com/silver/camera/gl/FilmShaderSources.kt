package com.silver.camera.gl

/**
 * Single-source-of-truth GLSL ES 3.00 shaders shared between the live TextureView preview
 * and the offscreen full-resolution photo exporter.
 */
object FilmShaderSources {

    const val FULLSCREEN_VERT = """#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;
out vec2 vTexCoord;

void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
    vTexCoord = aTexCoord;
}
"""

    /**
     * Flips Y during the final offscreen export pass so glReadPixels yields upright Bitmap rows.
     */
    const val EXPORT_FLIP_VERT = """#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;
out vec2 vTexCoord;

void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
    vTexCoord = vec2(aTexCoord.x, 1.0 - aTexCoord.y);
}
"""

    const val HDR_ALIGN_COPY_FRAG = """#version 300 es
precision highp float;

in vec2 vTexCoord;
out vec4 fragColor;

uniform sampler2D uSourceTex;
uniform vec2 uShiftUv;

void main() {
    vec2 uv = clamp(vTexCoord + uShiftUv, 0.0, 1.0);
    fragColor = vec4(texture(uSourceTex, uv).rgb, 1.0);
}
"""

    fun hdrWeightMapFragment(): String = """#version 300 es
precision highp float;

in vec2 vTexCoord;
out vec4 fragColor;

uniform sampler2D uUnderTex;
uniform sampler2D uAnchorTex;
uniform sampler2D uOverTex;
uniform vec2 uTexelSize;
uniform vec2 uUnderShiftUv;
uniform vec2 uOverShiftUv;
uniform float uUnderRatio;
uniform float uOverRatio;

float luminance(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

float localContrast(sampler2D tex, vec2 uv) {
    float c = luminance(texture(tex, uv).rgb);
    float l = luminance(texture(tex, uv - vec2(uTexelSize.x, 0.0)).rgb);
    float r = luminance(texture(tex, uv + vec2(uTexelSize.x, 0.0)).rgb);
    float d = luminance(texture(tex, uv - vec2(0.0, uTexelSize.y)).rgb);
    float u = luminance(texture(tex, uv + vec2(0.0, uTexelSize.y)).rgb);
    return abs(4.0 * c - (l + r + d + u));
}

float mertensScore(sampler2D tex, vec2 uv, vec3 c) {
    float lum = luminance(c);
    float contrast = localContrast(tex, uv) + 0.025;
    float sat = length(c - vec3(lum)) + 0.06;
    vec3 d = c - 0.50;
    float wellExposed = exp(-dot(d, d) / (2.0 * 0.23 * 0.23)) + 0.012;
    return contrast * sat * wellExposed;
}

void main() {
    vec2 uv = vTexCoord;
    vec3 sU = texture(uUnderTex, uv).rgb;
    vec3 sA = texture(uAnchorTex, uv).rgb;
    vec3 sO = texture(uOverTex, uv).rgb;

    float wU = mertensScore(uUnderTex, uv, sU);
    float wA = mertensScore(uAnchorTex, uv, sA);
    float wO = mertensScore(uOverTex, uv, sO);

    // Mask out shifted border pixels
    vec2 rawUvU = uv + uUnderShiftUv;
    vec2 rawUvO = uv + uOverShiftUv;
    if (rawUvU.x < 0.0 || rawUvU.x > 1.0 || rawUvU.y < 0.0 || rawUvU.y > 1.0) wU = 0.0;
    if (rawUvO.x < 0.0 || rawUvO.x > 1.0 || rawUvO.y < 0.0 || rawUvO.y > 1.0) wO = 0.0;

    // Exposure-ratio deghosting: attenuate moving objects unless anchor is clipped/crushed
    vec3 linU = pow(max(sU, 0.0), vec3(2.2));
    vec3 linA = pow(max(sA, 0.0), vec3(2.2));
    vec3 linO = pow(max(sO, 0.0), vec3(2.2));
    vec3 radU = linU / max(uUnderRatio, 0.05);
    vec3 radO = linO / max(uOverRatio, 0.05);
    float anchorMax = max(sA.r, max(sA.g, sA.b));
    float anchorMin = min(sA.r, min(sA.g, sA.b));
    float anchorLum = luminance(sA);

    float diffU = length(radU - linA) / max(length(linA), 0.08);
    float diffO = length(radO - linA) / max(length(linA), 0.08);
    float ghostU = (anchorMax > 0.85) ? 1.0 : (1.0 - smoothstep(0.40, 0.90, diffU));
    float ghostO = (anchorMin < 0.08) ? 1.0 : (1.0 - smoothstep(0.40, 0.90, diffO));

    wU *= ghostU;
    wO *= ghostO;

    // Strong highlight recovery from -2 EV when anchor highlights clip
    if (anchorMax > 0.82) {
        float hiMix = smoothstep(0.82, 0.98, anchorMax);
        wU = mix(wU, max(wU, 1.35), hiMix);
        wA *= (1.0 - 0.82 * hiMix);
        wO *= (1.0 - 0.95 * hiMix);
    }

    // Controlled shadow detail pull from +1.5 EV while keeping deepest blacks rich
    if (anchorLum < 0.22) {
        float shMix = (1.0 - smoothstep(0.06, 0.22, anchorLum)) * smoothstep(0.015, 0.06, anchorLum);
        wO = mix(wO, max(wO, 1.10 * ghostO), shMix);
        wU *= (1.0 - 0.85 * shMix);
    }

    float sumW = max(wU + wA + wO, 0.0001);
    fragColor = vec4(wU / sumW, wA / sumW, wO / sumW, 1.0);
}
"""

    const val PYRAMID_DOWNSAMPLE_FRAG = """#version 300 es
precision highp float;

in vec2 vTexCoord;
out vec4 fragColor;

uniform sampler2D uSourceTex;
uniform vec2 uTexelSize;

void main() {
    vec2 dx = vec2(uTexelSize.x, 0.0);
    vec2 dy = vec2(0.0, uTexelSize.y);

    vec4 sum = texture(uSourceTex, vTexCoord) * 0.25;
    sum += (texture(uSourceTex, vTexCoord - dx) +
            texture(uSourceTex, vTexCoord + dx) +
            texture(uSourceTex, vTexCoord - dy) +
            texture(uSourceTex, vTexCoord + dy)) * 0.125;
    sum += (texture(uSourceTex, vTexCoord - dx - dy) +
            texture(uSourceTex, vTexCoord + dx - dy) +
            texture(uSourceTex, vTexCoord - dx + dy) +
            texture(uSourceTex, vTexCoord + dx + dy)) * 0.0625;
    fragColor = sum;
}
"""

    const val HDR_PYRAMID_COLLAPSE_FRAG = """#version 300 es
precision highp float;

in vec2 vTexCoord;
out vec4 fragColor;

uniform int uIsCoarsest;
uniform sampler2D uPrevReconTex;
uniform sampler2D uWeightTex;
uniform sampler2D uCurU;
uniform sampler2D uNextU;
uniform sampler2D uCurA;
uniform sampler2D uNextA;
uniform sampler2D uCurO;
uniform sampler2D uNextO;

void main() {
    vec3 w = texture(uWeightTex, vTexCoord).rgb;
    float wSum = max(w.r + w.g + w.b, 0.0001);
    w /= wSum;

    vec3 curU = texture(uCurU, vTexCoord).rgb;
    vec3 curA = texture(uCurA, vTexCoord).rgb;
    vec3 curO = texture(uCurO, vTexCoord).rgb;

    if (uIsCoarsest == 1) {
        vec3 base = curU * w.r + curA * w.g + curO * w.b;
        fragColor = vec4(clamp(base, 0.0, 1.0), 1.0);
        return;
    }

    vec3 lapU = curU - texture(uNextU, vTexCoord).rgb;
    vec3 lapA = curA - texture(uNextA, vTexCoord).rgb;
    vec3 lapO = curO - texture(uNextO, vTexCoord).rgb;
    vec3 prevRecon = texture(uPrevReconTex, vTexCoord).rgb;

    vec3 recon = prevRecon + lapU * w.r + lapA * w.g + lapO * w.b;
    fragColor = vec4(clamp(recon, 0.0, 1.0), 1.0);
}
"""

    fun hdrFusionFragment(outputLinearFloat: Boolean = true): String {
        val outputExpr = if (outputLinearFloat) {
            "fragColor = vec4(max(hdrLin, 0.0), 1.0);"
        } else {
            "vec3 comp = hdrLin / (1.0 + hdrLin * 0.35);\n    fragColor = vec4(pow(clamp(comp, 0.0, 1.0), vec3(1.0 / 2.2)), 1.0);"
        }
        return """#version 300 es
precision highp float;

in vec2 vTexCoord;
out vec4 fragColor;

uniform sampler2D uAnchorTex;
uniform sampler2D uUnderTex;
uniform sampler2D uOverTex;
uniform vec2 uUnderShiftUv;
uniform vec2 uOverShiftUv;
uniform float uUnderRatio;
uniform float uOverRatio;

float exposedWeight(vec3 srgb) {
    float l = dot(srgb, vec3(0.2126, 0.7152, 0.0722));
    float d = l - 0.50;
    return exp(-12.5 * d * d) + 0.015;
}

void main() {
    vec2 uvA = vTexCoord;
    vec2 uvU = uvA + uUnderShiftUv;
    vec2 uvO = uvA + uOverShiftUv;

    vec3 sA = texture(uAnchorTex, uvA).rgb;
    vec3 sU = texture(uUnderTex, clamp(uvU, 0.0, 1.0)).rgb;
    vec3 sO = texture(uOverTex, clamp(uvO, 0.0, 1.0)).rgb;

    vec3 linA = pow(max(sA, 0.0), vec3(2.2));
    vec3 linU = pow(max(sU, 0.0), vec3(2.2));
    vec3 linO = pow(max(sO, 0.0), vec3(2.2));

    vec3 radU = linU / max(uUnderRatio, 0.05);
    vec3 radO = linO / max(uOverRatio, 0.05);

    float wA = exposedWeight(sA);
    float wU = exposedWeight(sU);
    float wO = exposedWeight(sO);

    // Bounds mask for shifted bracket UVs
    if (uvU.x < 0.0 || uvU.x > 1.0 || uvU.y < 0.0 || uvU.y > 1.0) wU = 0.0;
    if (uvO.x < 0.0 || uvO.x > 1.0 || uvO.y < 0.0 || uvO.y > 1.0) wO = 0.0;

    // Deghosting: reject pixels whose radiance diverges from anchor (unless anchor clipped)
    float anchorMax = max(sA.r, max(sA.g, sA.b));
    float anchorMin = min(sA.r, min(sA.g, sA.b));
    float diffU = length(radU - linA) / max(length(linA), 0.08);
    float diffO = length(radO - linA) / max(length(linA), 0.08);
    float ghostU = (anchorMax > 0.90) ? 1.0 : (1.0 - smoothstep(0.38, 0.88, diffU));
    float ghostO = (anchorMin < 0.08) ? 1.0 : (1.0 - smoothstep(0.38, 0.88, diffO));

    wU *= ghostU;
    wO *= ghostO;

    // Boost underexposed weight where anchor highlights clip, and overexposed weight in deep shadows
    if (anchorMax > 0.88) {
        float hiMix = smoothstep(0.88, 0.99, anchorMax);
        wU = mix(wU, max(wU, 1.4), hiMix);
        wA *= (1.0 - 0.72 * hiMix);
    }
    if (anchorMin < 0.09) {
        float shMix = 1.0 - smoothstep(0.01, 0.09, anchorMin);
        wO = mix(wO, max(wO, 1.25 * ghostO), shMix);
    }

    float sumW = max(wA + wU + wO, 0.0001);
    vec3 hdrLin = (linA * wA + radU * wU + radO * wO) / sumW;

    $outputExpr
}
"""
    }

    fun halationExtractFragment(
        isExternalOes: Boolean,
        isLinearInput: Boolean = false,
    ): String {
        val ext = if (isExternalOes) "#extension GL_OES_EGL_image_external_essl3 : require\n" else ""
        val samplerType = if (isExternalOes) "samplerExternalOES" else "sampler2D"
        val sampleExpr = if (isExternalOes) {
            "vec2 uv = (uTexMatrix * vec4(vTexCoord, 0.0, 1.0)).xy;\n    vec3 c = texture(uSourceTex, uv).rgb;"
        } else {
            "vec3 c = texture(uSourceTex, vTexCoord).rgb;"
        }
        val uniformMatrix = if (isExternalOes) "uniform mat4 uTexMatrix;\n" else ""
        val linearizeExpr = if (isLinearInput) {
            "vec3 lin = max(c, 0.0);"
        } else {
            "vec3 lin = pow(max(c, 0.0), vec3(2.2));"
        }

        return """#version 300 es
${ext}precision highp float;

in vec2 vTexCoord;
out vec4 fragColor;

uniform $samplerType uSourceTex;
$uniformMatrix
void main() {
    $sampleExpr
    $linearizeExpr
    float peak = max(lin.r, max(lin.g, lin.b));
    float energy = smoothstep(0.74, 1.05, peak);
    // Warm-biased anti-remjet scatter source
    vec3 scatter = lin * energy * vec3(1.0, 0.55, 0.25);
    fragColor = vec4(scatter, 1.0);
}
"""
    }

    const val GAUSSIAN_BLUR_FRAG = """#version 300 es
precision highp float;

in vec2 vTexCoord;
out vec4 fragColor;

uniform sampler2D uSourceTex;
uniform vec2 uDirection;

void main() {
    // 13-tap separable Gaussian blur
    float w0 = 0.1414;
    float w1 = 0.1328;
    float w2 = 0.1102;
    float w3 = 0.0806;
    float w4 = 0.0521;
    float w5 = 0.0297;
    float w6 = 0.0149;

    vec3 sum = texture(uSourceTex, vTexCoord).rgb * w0;
    sum += (texture(uSourceTex, vTexCoord + uDirection * 1.0).rgb +
            texture(uSourceTex, vTexCoord - uDirection * 1.0).rgb) * w1;
    sum += (texture(uSourceTex, vTexCoord + uDirection * 2.0).rgb +
            texture(uSourceTex, vTexCoord - uDirection * 2.0).rgb) * w2;
    sum += (texture(uSourceTex, vTexCoord + uDirection * 3.0).rgb +
            texture(uSourceTex, vTexCoord - uDirection * 3.0).rgb) * w3;
    sum += (texture(uSourceTex, vTexCoord + uDirection * 4.0).rgb +
            texture(uSourceTex, vTexCoord - uDirection * 4.0).rgb) * w4;
    sum += (texture(uSourceTex, vTexCoord + uDirection * 5.0).rgb +
            texture(uSourceTex, vTexCoord - uDirection * 5.0).rgb) * w5;
    sum += (texture(uSourceTex, vTexCoord + uDirection * 6.0).rgb +
            texture(uSourceTex, vTexCoord - uDirection * 6.0).rgb) * w6;

    fragColor = vec4(sum, 1.0);
}
"""

    fun ambientExtractFragment(): String {
        return """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;

in vec2 vTexCoord;
out vec4 fragColor;

uniform samplerExternalOES uSourceTex;
uniform mat4 uTexMatrix;
uniform int uFilmId;
uniform vec3 uBwFilterWeights;

void main() {
    vec2 uv = (uTexMatrix * vec4(vTexCoord, 0.0, 1.0)).xy;
    vec3 c = texture(uSourceTex, uv).rgb;
    if (uFilmId == 2) {
        float mono = dot(c, uBwFilterWeights);
        c = vec3(mono * 1.006, mono, mono * 0.990);
    } else if (uFilmId == 1) {
        c *= vec3(0.92, 0.99, 1.10);
    } else {
        c *= vec3(1.06, 1.01, 0.92);
    }
    fragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
"""
    }

    fun filmCompositeFragment(
        isExternalOes: Boolean,
        applyCropMask: Boolean,
        isLinearInput: Boolean = false,
    ): String {
        val ext = if (isExternalOes) "#extension GL_OES_EGL_image_external_essl3 : require\n" else ""
        val samplerType = if (isExternalOes) "samplerExternalOES" else "sampler2D"
        val uniformMatrix = if (isExternalOes) "uniform mat4 uTexMatrix;\n" else ""
        val uvVar = if (applyCropMask) "camUv" else "vTexCoord"
        val sampleExpr = if (isExternalOes) {
            "vec2 srcUv = (uTexMatrix * vec4($uvVar, 0.0, 1.0)).xy;\n    vec3 srgb = texture(uCameraTex, srcUv).rgb;"
        } else {
            "vec3 srgb = texture(uCameraTex, $uvVar).rgb;"
        }
        val ambientUniforms = if (applyCropMask) {
            "uniform sampler2D uAmbientTex;\nuniform vec4 uDisplayRect;\n"
        } else {
            ""
        }
        val cropCheck = if (applyCropMask) {
            """
    vec2 frameLocalUv = (vTexCoord - uDisplayRect.xy) / max(uDisplayRect.zw - uDisplayRect.xy, vec2(0.001));
    vec2 dMin = max(vec2(0.0) - frameLocalUv, vec2(0.0));
    vec2 dMax = max(frameLocalUv - vec2(1.0), vec2(0.0));
    float distOutside = length(dMin + dMax);
    if (distOutside > 0.0001) {
        vec2 bleedFrameUv = clamp(frameLocalUv, vec2(0.03), vec2(0.97));
        bleedFrameUv = mix(bleedFrameUv, vec2(0.5), clamp(distOutside * 0.35, 0.0, 0.28));
        vec2 bleedCamUv = mix(uCropRect.xy, uCropRect.zw, bleedFrameUv);
        vec3 amb = texture(uAmbientTex, bleedCamUv).rgb;
        float edgeGlow = exp(-distOutside * 9.5);
        float frostGain = mix(0.24, 0.54, edgeGlow);
        vec3 frosted = amb * frostGain + vec3(0.020, 0.023, 0.029) * (0.40 + 0.60 * edgeGlow);
        float frostNoise = (hash12(floor(gl_FragCoord.xy) + uGrainSeed * 3.1) - 0.5) * 0.022;
        frosted += vec3(frostNoise);
        frosted += amb * exp(-distOutside * 140.0) * 0.16;
        fragColor = vec4(clamp(frosted, 0.0, 1.0), 1.0);
        return;
    }
    vec2 camUv = mix(uCropRect.xy, uCropRect.zw, frameLocalUv);
"""
        } else {
            ""
        }

        return """#version 300 es
${ext}precision highp float;

in vec2 vTexCoord;
out vec4 fragColor;

uniform $samplerType uCameraTex;
uniform sampler2D uHalationTex;
uniform highp sampler3D uCustomLutTex;
$ambientUniforms$uniformMatrix
uniform int uFilmId;            // 0 = Color 200, 1 = ColorNight 800T, 2 = Pan 400, 3 = Custom DNG LUT
uniform int uCustomIsBw;
uniform int uUseBwFilterOverride;
uniform vec3 uBwFilterWeights;  // Linear RGB weights for Pan 400 & B&W custom filters
uniform float uHalationStrength;
uniform float uGrainStrength;
uniform float uGrainGridSize;
uniform float uFallbackWbShift; // <0 = cool tungsten fallback, 0 = hardware WB, >0 = warm daylight
uniform float uVignetteStrength;
uniform float uVignetteStart;
uniform vec4 uCropRect;         // (left, top, right, bottom)
uniform vec2 uFrameSize;
uniform float uGrainSeed;

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

vec3 filmicCurve(vec3 x, float contrast, float toe, float shoulder) {
    vec3 c = max(x + toe, 0.0);
    c = pow(c, vec3(contrast));
    return c / (c + shoulder) * (1.0 + shoulder);
}

float evalPchipSegment(float x, float x0, float y0, float m0, float x1, float y1, float m1) {
    float h = x1 - x0;
    float t = clamp((x - x0) / h, 0.0, 1.0);
    float t2 = t * t;
    float t3 = t2 * t;
    float h00 = 2.0 * t3 - 3.0 * t2 + 1.0;
    float h10 = t3 - 2.0 * t2 + t;
    float h01 = -2.0 * t3 + 3.0 * t2;
    float h11 = t3 - t2;
    return clamp(h00 * y0 + h10 * h * m0 + h01 * y1 + h11 * h * m1, 0.0, 1.0);
}

float color200MasterCurve(float x) {
    // ToneCurvePV2012: (0,0), (16,8), (52,48), (100,127), (151,188), (205,223), (255,249)
    if (x <= 0.0627451) return evalPchipSegment(x, 0.0, 0.0, 0.5000, 0.0627451, 0.0313725, 0.6577);
    if (x <= 0.2039216) return evalPchipSegment(x, 0.0627451, 0.0313725, 0.6577, 0.2039216, 0.1882353, 1.3145);
    if (x <= 0.3921569) return evalPchipSegment(x, 0.2039216, 0.1882353, 1.3145, 0.3921569, 0.4980392, 1.3876);
    if (x <= 0.5921569) return evalPchipSegment(x, 0.3921569, 0.4980392, 1.3876, 0.5921569, 0.7372549, 0.8431);
    if (x <= 0.8039216) return evalPchipSegment(x, 0.5921569, 0.7372549, 0.8431, 0.8039216, 0.8745098, 0.5762);
    return evalPchipSegment(x, 0.8039216, 0.8745098, 0.5762, 1.0, 0.9764706, 0.5200);
}

float color200RedCurve(float x) {
    // ToneCurvePV2012Red: (0,0), (20,0), (57,39), (90,81), (162,154), (255,255)
    if (x <= 0.0784314) return 0.0;
    if (x <= 0.2235294) return evalPchipSegment(x, 0.0784314, 0.0, 0.0, 0.2235294, 0.1529412, 1.1552);
    if (x <= 0.3529412) return evalPchipSegment(x, 0.2235294, 0.1529412, 1.1552, 0.3529412, 0.3176471, 1.1447);
    if (x <= 0.6352941) return evalPchipSegment(x, 0.3529412, 0.3176471, 1.1447, 0.6352941, 0.6039216, 1.0472);
    return evalPchipSegment(x, 0.6352941, 0.6039216, 1.0472, 1.0, 1.0, 1.0860);
}

float color200GreenCurve(float x) {
    // ToneCurvePV2012Green: (0,0), (7,0), (44,38), (155,148), (255,255)
    if (x <= 0.0274510) return 0.0;
    if (x <= 0.1725490) return evalPchipSegment(x, 0.0274510, 0.0, 0.0, 0.1725490, 0.1490196, 1.0117);
    if (x <= 0.6078431) return evalPchipSegment(x, 0.1725490, 0.1490196, 1.0117, 0.6078431, 0.5803922, 1.0297);
    return evalPchipSegment(x, 0.6078431, 0.5803922, 1.0297, 1.0, 1.0, 1.0700);
}

float color200BlueCurve(float x) {
    // ToneCurvePV2012Blue: (0,0), (44,36), (100,84), (212,206), (255,255)
    if (x <= 0.1725490) return evalPchipSegment(x, 0.0, 0.0, 0.8182, 0.1725490, 0.1411765, 0.8364);
    if (x <= 0.3921569) return evalPchipSegment(x, 0.1725490, 0.1411765, 0.8364, 0.3921569, 0.3294118, 0.9468);
    if (x <= 0.8313725) return evalPchipSegment(x, 0.3921569, 0.3294118, 0.9468, 0.8313725, 0.8078431, 1.1176);
    return evalPchipSegment(x, 0.8313725, 0.8078431, 1.1176, 1.0, 1.0, 1.1395);
}

vec3 rgbToHsl(vec3 c) {
    float maxC = max(c.r, max(c.g, c.b));
    float minC = min(c.r, min(c.g, c.b));
    float d = maxC - minC;
    float l = 0.5 * (maxC + minC);
    float s = (d < 0.0001) ? 0.0 : d / max(1.0 - abs(2.0 * l - 1.0), 0.0001);
    float h = 0.0;
    if (d >= 0.0001) {
        if (maxC == c.r) {
            h = (c.g - c.b) / d + (c.g < c.b ? 6.0 : 0.0);
        } else if (maxC == c.g) {
            h = (c.b - c.r) / d + 2.0;
        } else {
            h = (c.r - c.g) / d + 4.0;
        }
        h /= 6.0;
    }
    return vec3(h, clamp(s, 0.0, 1.0), clamp(l, 0.0, 1.0));
}

float hue2rgb(float p, float q, float t) {
    float tt = fract(t);
    if (tt < 1.0 / 6.0) return p + (q - p) * 6.0 * tt;
    if (tt < 0.5) return q;
    if (tt < 2.0 / 3.0) return p + (q - p) * (2.0 / 3.0 - tt) * 6.0;
    return p;
}

vec3 hslToRgb(vec3 hsl) {
    float h = hsl.x;
    float s = clamp(hsl.y, 0.0, 1.0);
    float l = clamp(hsl.z, 0.0, 1.0);
    if (s < 0.0001) return vec3(l);
    float q = (l < 0.5) ? (l * (1.0 + s)) : (l + s - l * s);
    float p = 2.0 * l - q;
    return vec3(
        hue2rgb(p, q, h + 1.0 / 3.0),
        hue2rgb(p, q, h),
        hue2rgb(p, q, h - 1.0 / 3.0)
    );
}

float hueBandWeight(float h, float center, float halfWidth) {
    float diff = abs(h - center);
    diff = min(diff, 1.0 - diff);
    float t = clamp(1.0 - diff / halfWidth, 0.0, 1.0);
    return t * t * (3.0 - 2.0 * t);
}

vec3 applyColor200Hsl(vec3 srgb) {
    vec3 hsl = rgbToHsl(srgb);
    float origH = hsl.x;
    float origSat = hsl.y;
    if (origSat < 0.01) return srgb;

    float satMask = smoothstep(0.05, 0.30, origSat);
    float lumMask = smoothstep(0.08, 0.28, hsl.z);
    float wYellow = hueBandWeight(origH, 0.1667, 0.11);
    float wGreen  = hueBandWeight(origH, 0.3333, 0.12);
    float wAqua   = hueBandWeight(origH, 0.5000, 0.12);
    float wBlue   = hueBandWeight(origH, 0.6389, 0.14);

    // Yellow: Hue -17, Sat -20, Lum +20
    hsl.x -= 0.0142 * wYellow;
    hsl.y *= (1.0 - 0.20 * wYellow);
    hsl.z += 0.055 * wYellow * satMask * lumMask;

    // Green: Sat -10
    hsl.y *= (1.0 - 0.10 * wGreen);

    // Aqua: Sat +17 (gated from deep blacks)
    hsl.y *= (1.0 + 0.17 * wAqua * lumMask);

    // Blue: Hue -20, Sat +46, Lum +45 (gated from deep blacks)
    hsl.x -= 0.0250 * wBlue;
    hsl.y *= (1.0 + 0.46 * wBlue * lumMask);
    hsl.z += 0.125 * wBlue * satMask * lumMask;

    hsl.x = fract(hsl.x);
    hsl.y = clamp(hsl.y, 0.0, 1.0);
    hsl.z = clamp(hsl.z, 0.0, 1.0);
    return hslToRgb(hsl);
}

float softHighlightRolloff(float v) {
    return (v > 0.85) ? (0.85 + 0.15 * tanh((v - 0.85) / 0.35)) : v;
}

float hdrHighlightShoulder(float v) {
    return (v > 0.85) ? (0.85 + 0.15 * tanh((v - 0.85) / 0.65)) : v;
}

vec3 applyColor200(vec3 lin) {
    // Color 200D (Lightroom PV2012 reference): Exposure +0.35 EV with soft highlight rolloff
    vec3 exposed = lin * 1.27456;
    exposed = vec3(
        softHighlightRolloff(exposed.r),
        softHighlightRolloff(exposed.g),
        softHighlightRolloff(exposed.b)
    );

    // Perceptual sRGB space: Contrast -100 -> HSL mixer -> PV2012 Master & RGB curves
    vec3 s = pow(clamp(exposed, 0.0, 1.0), vec3(1.0 / 2.2));
    s = clamp(s + 0.062 * sin(6.2831853 * s), 0.0, 1.0);
    s = applyColor200Hsl(s);

    s = vec3(
        color200MasterCurve(s.r),
        color200MasterCurve(s.g),
        color200MasterCurve(s.b)
    );
    vec3 curved = vec3(
        color200RedCurve(s.r),
        color200GreenCurve(s.g),
        color200BlueCurve(s.b)
    );
    // Taper chromatic split in deepest blacks so Red-toe clip never turns blacks electric blue
    float baseLum = dot(s, vec3(0.2126, 0.7152, 0.0722));
    float splitAmt = 0.22 + 0.78 * smoothstep(0.04, 0.28, baseLum);
    float avgC = (curved.r + curved.g + curved.b) / 3.0;
    s = mix(vec3(avgC), curved, splitAmt);

    return pow(clamp(s, 0.0, 1.0), vec3(2.2));
}

vec3 applyColorNight800T(vec3 lin) {
    vec3 col = lin;
    // Tungsten motion-picture matrix: cyan-teal shadows, neutral-warm skin/neon highlights
    mat3 cineMat = mat3(
        1.02, -0.02, -0.01,
       -0.02,  1.01,  0.03,
       -0.03,  0.04,  1.06
    );
    col = clamp(cineMat * col, 0.0, 1.5);
    float lum = dot(col, vec3(0.2126, 0.7152, 0.0722));
    float shadowMask = smoothstep(0.004, 0.08, lum) * pow(1.0 - clamp(lum, 0.0, 1.0), 2.2);
    vec3 cyanShadow = vec3(-0.004, 0.005, 0.010) * shadowMask;
    col = max(col + cyanShadow, 0.0);
    col = filmicCurve(col, 1.12, 0.005, 0.22);
    float l2 = dot(col, vec3(0.2126, 0.7152, 0.0722));
    col = mix(vec3(l2), col, 1.08);
    return clamp(col, 0.0, 1.0);
}

vec3 applyPan400(vec3 lin) {
    // Panchromatic B&W conversion via optical filter channel weights
    float mono = clamp(dot(lin, uBwFilterWeights), 0.0, 1.5);
    // Tri-X 400 high-contrast curve: deep blacks, punchy midtones, smooth silver rolloff
    float c = pow(max(mono, 0.0001), 1.20);
    c = c / (c + 0.19) * 1.19;
    c = smoothstep(0.012, 0.992, c);
    // Subtle silver-gelatin neutral warmth
    return clamp(vec3(c * 1.006, c, c * 0.990), 0.0, 1.0);
}

void main() {
$cropCheck
    $sampleExpr
    ${if (isLinearInput) "vec3 lin = max(srgb, 0.0);\n    lin = vec3(\n        hdrHighlightShoulder(lin.r),\n        hdrHighlightShoulder(lin.g),\n        hdrHighlightShoulder(lin.b)\n    );" else "vec3 lin = pow(max(srgb, 0.0), vec3(2.2));"}

    // Continuous WB temperature shift (custom Kelvin or fallback when hardware AWB presets unavailable)
    if (abs(uFallbackWbShift) > 0.005) {
        float t = clamp(uFallbackWbShift, -1.35, 1.35);
        vec3 wbGain = (t < 0.0)
            ? mix(vec3(1.0), vec3(0.82, 0.97, 1.28), -t)
            : mix(vec3(1.0), vec3(1.24, 1.03, 0.78), t);
        lin *= wbGain;
    }

    // Universal linear-light anti-remjet red-orange halation (available for any film stock)
    if (uHalationStrength > 0.001) {
        vec3 halo = texture(uHalationTex, $uvVar).rgb;
        vec3 halationGlow = vec3(1.0, 0.23, 0.045) * (halo.r * 0.75 + halo.g * 0.25) * uHalationStrength * 1.20;
        lin += halationGlow;
        lin = lin / (1.0 + lin * 0.14);
    }

    vec3 graded;
    if (uFilmId == 1) {
        graded = applyColorNight800T(lin);
    } else if (uFilmId == 2) {
        graded = applyPan400(lin);
    } else if (uFilmId == 3) {
        vec3 lutIn;
        if (uCustomIsBw == 1 && uUseBwFilterOverride == 1) {
            float m = clamp(dot(lin, uBwFilterWeights), 0.0, 1.0);
            lutIn = vec3(pow(m, 1.0 / 2.2));
        } else {
            lutIn = pow(clamp(lin, 0.0, 1.0), vec3(1.0 / 2.2));
        }
        vec3 lutCoord = (lutIn * 32.0 + 0.5) / 33.0;
        vec3 lutSrgb = texture(uCustomLutTex, lutCoord).rgb;
        graded = pow(clamp(lutSrgb, 0.0, 1.0), vec3(2.2));
    } else {
        graded = applyColor200(lin);
    }

    vec3 outSrgb = pow(clamp(graded, 0.0, 1.0), vec3(1.0 / 2.2));

    // Crop-local UV [0..1] inside active aspect frame for consistent grain & vignette
    vec2 cropSpan = max(uCropRect.zw - uCropRect.xy, vec2(0.01));
    vec2 cropLocalUv = ${if (applyCropMask) "frameLocalUv" else "(vTexCoord - uCropRect.xy) / cropSpan"};
    float cropAspect = ${if (applyCropMask) "max(uFrameSize.x, 1.0) / max(uFrameSize.y, 1.0)" else "(cropSpan.x * max(uFrameSize.x, 1.0)) / (cropSpan.y * max(uFrameSize.y, 1.0))"};

    // Resolution-normalized film grain (user-controlled density & amount)
    if (uGrainStrength > 0.0005) {
        float grainBase = max(uGrainGridSize, 200.0);
        vec2 grainGrid = (cropAspect >= 1.0)
            ? vec2(grainBase * cropAspect, grainBase)
            : vec2(grainBase, grainBase / max(cropAspect, 0.1));
        vec2 grainCell = floor(cropLocalUv * grainGrid);
        float n1 = hash12(grainCell + uGrainSeed * 17.31);
        float n2 = hash12(grainCell * 1.37 + uGrainSeed * 43.17);
        float gaussianApprox = (n1 + n2 - 1.0); // [-1..1] triangular distribution

        float lum = dot(outSrgb, vec3(0.299, 0.587, 0.114));
        float midtoneEnv = 4.0 * lum * (1.0 - lum);
        float grainAmt = uGrainStrength * (0.35 + 0.65 * midtoneEnv);

        if (uFilmId == 2 || (uFilmId == 3 && uCustomIsBw == 1)) {
            outSrgb += vec3(gaussianApprox * grainAmt);
        } else {
            float nChroma = (hash12(grainCell + uGrainSeed * 91.7) - 0.5) * 0.35;
            outSrgb += vec3(
                gaussianApprox * grainAmt + nChroma * grainAmt,
                gaussianApprox * grainAmt,
                gaussianApprox * grainAmt - nChroma * grainAmt
            );
        }
    }

    // Optical corner vignette inside the cropped frame
    vec2 centered = cropLocalUv - 0.5;
    float distSq = dot(centered, centered);
    float vignette = 1.0 - smoothstep(uVignetteStart, uVignetteStart + 0.46, distSq) * max(uVignetteStrength, 0.0);
    outSrgb *= vignette;

    fragColor = vec4(clamp(outSrgb, 0.0, 1.0), 1.0);
}
"""
    }
}
