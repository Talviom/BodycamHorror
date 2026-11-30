package com.talviom.bodycamhorror.compat.oculus;

import com.talviom.bodycamhorror.client.EmergencyLights;
import com.talviom.bodycamhorror.client.ShaderState;
import net.irisshaders.iris.gl.uniform.FloatSupplier;
import net.irisshaders.iris.gl.uniform.UniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.function.Supplier;

/**
 * Свои uniform-переменные для шейдера. Вызывается только из миксина в Oculus,
 * поэтому без Oculus этот класс никогда не загружается.
 *
 * В шейдере: uniform float bhFlashlight; uniform float bhFear;
 * 1.1: uniform vec4 bhLamp0..7 (аварийная лампа: xyz от камеры, w яркость), uniform vec3 bhLampMin0..7, bhLampMax0..7
 * (коробка, куда доходит её свет), см. client/EmergencyLights;
 * uniform float bhFog (1.0, туман на улице, 0..1);
 * Без нашего мода шейдер получает 0 (фонарика нет, страха нет).
 */
public final class OculusUniforms {
    private OculusUniforms() {}

    public static void register(UniformHolder uniforms) {
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "bhFlashlight", (FloatSupplier) ShaderState::flashlight);
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "bhFear", (FloatSupplier) ShaderState::fear);
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "bhFog", (FloatSupplier) ShaderState::fog);
        for (int i = 0; i < EmergencyLights.SLOTS; i++) {
            final int slot = i;
            uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "bhLamp" + i, (Supplier<Vector4f>) () -> EmergencyLights.lamp(slot));
            uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "bhLampMin" + i, (Supplier<Vector3f>) () -> EmergencyLights.boxMin(slot));
            uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "bhLampMax" + i, (Supplier<Vector3f>) () -> EmergencyLights.boxMax(slot));
        }
    }
}
