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

    fun halationExtractFragment(isExternalOes: Boolean): String {
        val ext = if (isExternalOes) "#extension GL_OES_EGL_image_external_essl3 : require\n" else ""
        val samplerType = if (isExternalOes) "samplerExternalOES" else "sampler2D"
        val sampleExpr = if (isExternalOes) {
            "vec2 uv = (uTexMatrix * vec4(vTexCoord, 0.0, 1.0)).xy;\n    vec3 c = texture(uSourceTex, uv).rgb;"
        } else {
            "vec3 c = texture(uSourceTex, vTexCoord).rgb;"
        }
        val uniformMatrix = if (isExternalOes) "uniform mat4 uTexMatrix;\n" else ""

        return """#version 300 es
${ext}precision highp float;

in vec2 vTexCoord;
out vec4 fragColor;

uniform $samplerType uSourceTex;
$uniformMatrix
void main() {
    $sampleExpr
    vec3 lin = pow(max(c, 0.0), vec3(2.2));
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

    fun filmCompositeFragment(
        isExternalOes: Boolean,
        applyCropMask: Boolean,
    ): String {
        val ext = if (isExternalOes) "#extension GL_OES_EGL_image_external_essl3 : require\n" else ""
        val samplerType = if (isExternalOes) "samplerExternalOES" else "sampler2D"
        val uniformMatrix = if (isExternalOes) "uniform mat4 uTexMatrix;\n" else ""
        val sampleExpr = if (isExternalOes) {
            "vec2 srcUv = (uTexMatrix * vec4(vTexCoord, 0.0, 1.0)).xy;\n    vec3 srgb = texture(uCameraTex, srcUv).rgb;"
        } else {
            "vec3 srgb = texture(uCameraTex, vTexCoord).rgb;"
        }
        val cropCheck = if (applyCropMask) {
            """
    if (vTexCoord.x < uCropRect.x || vTexCoord.x > uCropRect.z ||
        vTexCoord.y < uCropRect.y || vTexCoord.y > uCropRect.w) {
        fragColor = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }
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
$uniformMatrix
uniform int uFilmId;            // 0 = Color 200, 1 = ColorNight 800T, 2 = Pan 400
uniform vec3 uBwFilterWeights;  // Linear RGB weights for Pan 400
uniform float uHalationStrength;
uniform float uGrainStrength;
uniform float uFallbackWbShift; // <0 = cool tungsten fallback, 0 = hardware WB, >0 = warm daylight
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

vec3 applyColor200(vec3 lin) {
    // Kodak Gold 200 inspired warm matrix: golden highlights, rich olive greens, clean sky blues
    mat3 goldMat = mat3(
        1.06,  0.03, -0.02,
        0.04,  0.99,  0.01,
       -0.06, -0.02,  0.92
    );
    vec3 col = clamp(goldMat * lin, 0.0, 1.5);
    float lum = dot(col, vec3(0.2126, 0.7152, 0.0722));
    // Warm golden highlight lift & gentle cool-amber deep shadow toe
    vec3 shadowSplit = vec3(0.006, 0.008, 0.014) * pow(1.0 - clamp(lum, 0.0, 1.0), 2.5);
    vec3 highlightGold = vec3(0.038, 0.020, -0.010) * smoothstep(0.32, 0.92, lum);
    col = col + shadowSplit + highlightGold;
    col = filmicCurve(col, 1.08, 0.009, 0.24);
    // Gentle midtone vibrance
    float l2 = dot(col, vec3(0.2126, 0.7152, 0.0722));
    col = mix(vec3(l2), col, 1.12);
    return clamp(col, 0.0, 1.0);
}

vec3 applyColorNight800T(vec3 lin, vec2 uv) {
    vec3 col = lin;
    if (uHalationStrength > 0.001) {
        vec3 halo = texture(uHalationTex, uv).rgb;
        // CineStill 800T signature red-orange anti-remjet scatter
        vec3 halationGlow = vec3(1.0, 0.23, 0.045) * (halo.r * 0.75 + halo.g * 0.25) * uHalationStrength * 1.20;
        col += halationGlow;
        col = col / (1.0 + col * 0.14);
    }
    // Tungsten motion-picture matrix: cyan-teal shadows, neutral-warm skin/neon highlights
    mat3 cineMat = mat3(
        1.02, -0.02, -0.01,
       -0.02,  1.01,  0.03,
       -0.03,  0.04,  1.06
    );
    col = clamp(cineMat * col, 0.0, 1.5);
    float lum = dot(col, vec3(0.2126, 0.7152, 0.0722));
    vec3 cyanShadow = vec3(-0.012, 0.014, 0.030) * pow(1.0 - clamp(lum, 0.0, 1.0), 2.2);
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
    vec3 lin = pow(max(srgb, 0.0), vec3(2.2));

    // Optional fallback WB shift only if hardware AWB presets were unavailable
    if (uFallbackWbShift < -0.05) {
        // Cool 3200K tungsten shift
        lin *= vec3(0.84, 0.98, 1.24);
    } else if (uFallbackWbShift > 0.05) {
        // Warm 5500K daylight nudge
        lin *= vec3(1.06, 1.01, 0.92);
    }

    vec3 graded;
    if (uFilmId == 1) {
        graded = applyColorNight800T(lin, vTexCoord);
    } else if (uFilmId == 2) {
        graded = applyPan400(lin);
    } else {
        graded = applyColor200(lin);
    }

    vec3 outSrgb = pow(clamp(graded, 0.0, 1.0), vec3(1.0 / 2.2));

    // Crop-local UV [0..1] inside active aspect frame for consistent grain & vignette
    vec2 cropSpan = max(uCropRect.zw - uCropRect.xy, vec2(0.01));
    vec2 cropLocalUv = (vTexCoord - uCropRect.xy) / cropSpan;
    float cropAspect = (cropSpan.x * max(uFrameSize.x, 1.0)) / (cropSpan.y * max(uFrameSize.y, 1.0));

    // Resolution-normalized film grain (~1400 silver grains along short edge)
    vec2 grainGrid = (cropAspect >= 1.0)
        ? vec2(1400.0 * cropAspect, 1400.0)
        : vec2(1400.0, 1400.0 / max(cropAspect, 0.1));
    vec2 grainCell = floor(cropLocalUv * grainGrid);
    float n1 = hash12(grainCell + uGrainSeed * 17.31);
    float n2 = hash12(grainCell * 1.37 + uGrainSeed * 43.17);
    float gaussianApprox = (n1 + n2 - 1.0); // [-1..1] triangular distribution

    float lum = dot(outSrgb, vec3(0.299, 0.587, 0.114));
    float midtoneEnv = 4.0 * lum * (1.0 - lum);
    float grainAmt = uGrainStrength * (0.35 + 0.65 * midtoneEnv);

    if (uFilmId == 2) {
        outSrgb += vec3(gaussianApprox * grainAmt);
    } else {
        float nChroma = (hash12(grainCell + uGrainSeed * 91.7) - 0.5) * 0.35;
        outSrgb += vec3(
            gaussianApprox * grainAmt + nChroma * grainAmt,
            gaussianApprox * grainAmt,
            gaussianApprox * grainAmt - nChroma * grainAmt
        );
    }

    // Gentle optical corner vignette inside the cropped frame
    vec2 centered = cropLocalUv - 0.5;
    float distSq = dot(centered, centered);
    float vignette = 1.0 - smoothstep(0.18, 0.62, distSq) * 0.075;
    outSrgb *= vignette;

    fragColor = vec4(clamp(outSrgb, 0.0, 1.0), 1.0);
}
"""
    }
}
