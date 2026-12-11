package com.devimpact.gamestudio.desktop

import androidx.compose.ui.input.key.Key
import com.devimpact.gamestudio.core.VehicleInput
import com.devimpact.gamestudio.core.VehicleMobility
import org.lwjgl.glfw.GLFW
import org.lwjgl.glfw.GLFWGamepadState
import kotlin.math.abs

internal data class VehicleGamepadSnapshot(
    val name: String? = null,
    val steering: Float = 0f,
    val throttle: Float = 0f,
    val brake: Float = 0f,
    val rightX: Float = 0f,
    val rightY: Float = 0f,
    val reverse: Boolean = false,
    val brakeButton: Boolean = false
)

internal object VehicleControlMapper {
    private fun axis(value: Float): Float {
        val deadZone = 0.16f
        if (!value.isFinite() || abs(value) <= deadZone) return 0f
        return (if (value > 0f) value - deadZone else value + deadZone) / (1f - deadZone)
    }

    fun fromKeyboard(keys: Set<Key>): VehicleInput {
        val throttle = (if (Key.W in keys) 1f else 0f) - (if (Key.S in keys) 1f else 0f)
        val steering = (if (Key.D in keys) 1f else 0f) - (if (Key.A in keys) 1f else 0f)
        val vertical = (if (Key.E in keys) 1f else 0f) - (if (Key.Q in keys) 1f else 0f)
        val pitch = (if (Key.DirectionUp in keys) 1f else 0f) - (if (Key.DirectionDown in keys) 1f else 0f)
        val horizontal = (if (Key.DirectionRight in keys) 1f else 0f) - (if (Key.DirectionLeft in keys) 1f else 0f)
        return VehicleInput(
            throttle = throttle,
            steering = if (steering != 0f) steering else horizontal,
            brake = if (Key.Spacebar in keys) 1f else 0f,
            vertical = vertical,
            pitch = pitch,
            roll = horizontal
        )
    }

    fun combine(keyboard: VehicleInput, pad: VehicleGamepadSnapshot, mobility: VehicleMobility): VehicleInput {
        val padThrottle = if (pad.reverse) -pad.throttle else pad.throttle
        val steering = (keyboard.steering + pad.steering).coerceIn(-1f, 1f)
        val rightY = -pad.rightY
        val air = mobility == VehicleMobility.AIR
        val verticalPad = if (mobility in setOf(VehicleMobility.SPACE, VehicleMobility.SUBMERGED, VehicleMobility.HOVER)) rightY else 0f
        return VehicleInput(
            throttle = (keyboard.throttle + padThrottle).coerceIn(-1f, 1f),
            steering = steering,
            brake = maxOf(keyboard.brake, pad.brake, if (pad.brakeButton) 1f else 0f),
            vertical = (keyboard.vertical + verticalPad).coerceIn(-1f, 1f),
            pitch = (keyboard.pitch + if (air) rightY else 0f).coerceIn(-1f, 1f),
            roll = (keyboard.roll + if (air) pad.rightX else 0f).coerceIn(-1f, 1f)
        )
    }

    fun hasActiveInput(input: VehicleInput): Boolean =
        abs(input.throttle) > 0.001f || abs(input.steering) > 0.001f ||
            input.brake > 0.001f || abs(input.vertical) > 0.001f ||
            abs(input.pitch) > 0.001f || abs(input.roll) > 0.001f
}

/** Polls GLFW's standardized gamepad mapping; keyboard control remains available without a pad. */
internal class VehicleGamepadRuntime : AutoCloseable {
    private val initialized = runCatching { GLFW.glfwInit() }.getOrDefault(false)
    private val state: GLFWGamepadState? = if (initialized) runCatching { GLFWGamepadState.calloc() }.getOrNull() else null

    fun poll(): VehicleGamepadSnapshot {
        if (!initialized) return VehicleGamepadSnapshot()
        val gamepadState = state ?: return VehicleGamepadSnapshot()
        return runCatching {
            GLFW.glfwPollEvents()
            for (joystick in GLFW.GLFW_JOYSTICK_1..GLFW.GLFW_JOYSTICK_LAST) {
                if (!GLFW.glfwJoystickPresent(joystick)) continue
                if (!GLFW.glfwGetGamepadState(joystick, gamepadState)) continue
                val name = GLFW.glfwGetGamepadName(joystick) ?: GLFW.glfwGetJoystickName(joystick) ?: "Gamepad"
                val leftX = axis(gamepadState.axes(GLFW.GLFW_GAMEPAD_AXIS_LEFT_X))
                val leftTrigger = ((state.axes(GLFW.GLFW_GAMEPAD_AXIS_LEFT_TRIGGER) + 1f) * 0.5f).coerceIn(0f, 1f)
                val rightTrigger = ((state.axes(GLFW.GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER) + 1f) * 0.5f).coerceIn(0f, 1f)
                val rightX = axis(state.axes(GLFW.GLFW_GAMEPAD_AXIS_RIGHT_X))
                val rightY = axis(state.axes(GLFW.GLFW_GAMEPAD_AXIS_RIGHT_Y))
                val reverse = gamepadState.buttons(GLFW.GLFW_GAMEPAD_BUTTON_B).toInt() == GLFW.GLFW_PRESS
                val brakeButton = state.buttons(GLFW.GLFW_GAMEPAD_BUTTON_A).toInt() == GLFW.GLFW_PRESS
                return VehicleGamepadSnapshot(name, leftX, rightTrigger, leftTrigger, rightX, rightY, reverse, brakeButton)
            }
            VehicleGamepadSnapshot()
        }.getOrDefault(VehicleGamepadSnapshot())
    }

    private fun axis(value: Float): Float {
        val deadZone = 0.16f
        if (!value.isFinite() || abs(value) <= deadZone) return 0f
        return (if (value > 0f) value - deadZone else value + deadZone) / (1f - deadZone)
    }

    override fun close() {
        runCatching { state?.free() }
        if (initialized) runCatching { GLFW.glfwTerminate() }
    }
}
