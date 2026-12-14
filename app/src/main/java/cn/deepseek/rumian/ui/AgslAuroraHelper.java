package cn.deepseek.rumian.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RuntimeShader;
import android.os.Build;

/**
 * API 33+ AGSL GPU 克制双主题光场着色器：
 * - 暗夜月影（uLight < 0.5）：深黑曜石底配一抹柔和顶部月光雾霭，彻底告别浑浊蓝紫；
 * - 晨雾凝光（uLight >= 0.5）：清透晨雾灰白底配柔和上缘天光。
 */
final class AgslAuroraHelper {

    private static final String SHADER_SRC = ""
            + "uniform float2 uRes;\n"
            + "uniform float2 uTouch;\n"
            + "uniform float uTouchAlpha;\n"
            + "uniform float uShift;\n"
            + "uniform float uStyle;\n"
            + "uniform float uLight;\n"
            + "half4 main(float2 fragCoord) {\n"
            + "    float2 res = max(uRes, float2(1.0, 1.0));\n"
            + "    float2 uv = fragCoord / res;\n"
            + "    float aspect = res.x / res.y;\n"
            + "    float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.5);\n"
            + "    float3 col;\n"
            + "\n"
            + "    if (uLight >= 0.5) {\n"
            + "        // 晨雾凝光（浅色）：温润瓷白纸感基底 + 克制顶部日光微晕\n"
            + "        float3 lTop = float3(0.976, 0.969, 0.949);\n"
            + "        float3 lBot = float3(0.953, 0.945, 0.925);\n"
            + "        col = mix(lTop, lBot, smoothstep(0.0, 0.92, uv.y));\n"
            + "\n"
            + "        float2 p1 = float2((0.10 + uShift * 0.14) * aspect, -0.36);\n"
            + "        float d1 = length(p - p1);\n"
            + "        col += float3(0.014, 0.006, -0.010) * exp(-d1 * d1 * 2.5);\n"
            + "\n"
            + "        if (uTouchAlpha > 0.005) {\n"
            + "            float2 tp = float2((uTouch.x / res.x - 0.5) * aspect, uTouch.y / res.y - 0.5);\n"
            + "            float dt = length(p - tp);\n"
            + "            col += float3(0.010, 0.003, -0.008) * (exp(-dt * dt * 13.0) * uTouchAlpha);\n"
            + "        }\n"
            + "    } else {\n"
            + "        // 暗夜月影（深色）：深邃黑曜石基底 + 极克制顶部鎏金香槟月晕\n"
            + "        float3 dTop = float3(0.035, 0.038, 0.049);\n"
            + "        float3 dMid = float3(0.027, 0.030, 0.039);\n"
            + "        float3 dBot = float3(0.020, 0.022, 0.029);\n"
            + "        col = mix(dTop, dMid, smoothstep(0.0, 0.55, uv.y));\n"
            + "        col = mix(col, dBot, smoothstep(0.55, 1.0, uv.y));\n"
            + "\n"
            + "        float2 p1 = float2((-0.12 + uShift * 0.14) * aspect, -0.38);\n"
            + "        float d1 = length(p - p1);\n"
            + "        col += float3(0.11, 0.10, 0.08) * (0.20 * exp(-d1 * d1 * 2.4));\n"
            + "\n"
            + "        float2 pm = float2(0.0, -0.30);\n"
            + "        float dm = length(p - pm);\n"
            + "        col += float3(0.894, 0.773, 0.565) * (0.042 * exp(-dm * dm * 4.0));\n"
            + "\n"
            + "        if (uStyle > 0.5) {\n"
            + "            float2 pw = float2(0.0, 0.52);\n"
            + "            float dw = length(p - pw);\n"
            + "            col += float3(0.894, 0.773, 0.565) * (0.050 * exp(-dw * dw * 3.8));\n"
            + "        }\n"
            + "\n"
            + "        if (uTouchAlpha > 0.005) {\n"
            + "            float2 tp = float2((uTouch.x / res.x - 0.5) * aspect, uTouch.y / res.y - 0.5);\n"
            + "            float dt = length(p - tp);\n"
            + "            float halo = exp(-dt * dt * 13.0) * uTouchAlpha;\n"
            + "            col += float3(0.894, 0.773, 0.565) * (0.060 * halo);\n"
            + "        }\n"
            + "    }\n"
            + "\n"
            + "    // IGN 抖动消除 8-bit 色阶条带\n"
            + "    float noise = (fract(sin(dot(fragCoord, float2(12.9898, 78.233))) * 43758.5453) - 0.5) / 255.0;\n"
            + "    col = clamp(col + noise, 0.0, 1.0);\n"
            + "    return half4(half3(col), 1.0);\n"
            + "}\n";

    private final RuntimeShader shader;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private AgslAuroraHelper(RuntimeShader shader) {
        this.shader = shader;
    }

    static AgslAuroraHelper tryCreate() {
        if (Build.VERSION.SDK_INT < 33) return null;
        try {
            return new AgslAuroraHelper(new RuntimeShader(SHADER_SRC));
        } catch (Throwable ignored) {
            return null;
        }
    }

    boolean draw(Canvas c, int w, int h, float touchX, float touchY,
                 float touchAlpha, float shift, int style, boolean isLight) {
        if (Build.VERSION.SDK_INT < 33 || w <= 0 || h <= 0) return false;
        try {
            shader.setFloatUniform("uRes", (float) w, (float) h);
            shader.setFloatUniform("uTouch", touchX, touchY);
            shader.setFloatUniform("uTouchAlpha", touchAlpha);
            shader.setFloatUniform("uShift", shift);
            shader.setFloatUniform("uStyle", style > 0 ? 1.0f : 0.0f);
            shader.setFloatUniform("uLight", (style == AuroraView.STYLE_MAIN && isLight) ? 1.0f : 0.0f);
            paint.setShader(shader);
            c.drawRect(0f, 0f, (float) w, (float) h, paint);
            paint.setShader(null);
            return true;
        } catch (Throwable ignored) {
            paint.setShader(null);
            return false;
        }
    }
}
