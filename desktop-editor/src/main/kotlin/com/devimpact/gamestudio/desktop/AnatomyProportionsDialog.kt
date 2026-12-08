package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.devimpact.gamestudio.core.HumanBodyProportions

@Composable
fun AnatomyProportionsDialog(
    initial: HumanBodyProportions,
    onDismiss: () -> Unit,
    onApply: (HumanBodyProportions) -> Unit
) {
    val initialValues = linkedMapOf(
        "Head width" to initial.headWidth,
        "Head height" to initial.headHeight,
        "Head depth" to initial.headDepth,
        "Neck width" to initial.neckWidth,
        "Neck length" to initial.neckLength,
        "Shoulder width" to initial.shoulderWidth,
        "Shoulder depth" to initial.shoulderDepth,
        "Chest width" to initial.chestWidth,
        "Chest depth" to initial.chestDepth,
        "Waist width" to initial.waistWidth,
        "Waist depth" to initial.waistDepth,
        "Pelvis width" to initial.hipWidth,
        "Pelvis depth" to initial.hipDepth,
        "Upper arm length" to initial.upperArmLength,
        "Forearm length" to initial.forearmLength,
        "Upper arm width" to initial.upperArmWidth,
        "Forearm width" to initial.forearmWidth,
        "Thigh length" to initial.upperLegLength,
        "Lower leg length" to initial.lowerLegLength,
        "Thigh width" to initial.thighWidth,
        "Calf width" to initial.calfWidth,
        "Muscle mass (0–1)" to initial.muscularity,
        "Body fat (0–1)" to initial.bodyFat
    )
    var values by remember(initial) {
        mutableStateOf(initialValues.mapValues { it.value.toString() })
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Independent body proportions") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text("Each multiplier changes generated mesh geometry. Proportion range: 0.55–1.60. Muscle mass and body fat are independent normalized controls from 0.00 to 1.00.")
                initialValues.keys.forEach { label ->
                    OutlinedTextField(
                        value = values[label].orEmpty(),
                        onValueChange = { values = values + (label to it); error = null },
                        label = { Text(label) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
                error?.let { Text(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                fun value(label: String): Float = values[label]?.toFloatOrNull()
                    ?: throw IllegalArgumentException("$label must be a number")
                runCatching {
                    initial.copy(
                        headWidth = value("Head width"),
                        headHeight = value("Head height"),
                        headDepth = value("Head depth"),
                        neckWidth = value("Neck width"),
                        neckLength = value("Neck length"),
                        shoulderWidth = value("Shoulder width"),
                        shoulderDepth = value("Shoulder depth"),
                        chestWidth = value("Chest width"),
                        chestDepth = value("Chest depth"),
                        waistWidth = value("Waist width"),
                        waistDepth = value("Waist depth"),
                        hipWidth = value("Pelvis width"),
                        hipDepth = value("Pelvis depth"),
                        upperArmLength = value("Upper arm length"),
                        forearmLength = value("Forearm length"),
                        upperArmWidth = value("Upper arm width"),
                        forearmWidth = value("Forearm width"),
                        upperLegLength = value("Thigh length"),
                        lowerLegLength = value("Lower leg length"),
                        thighWidth = value("Thigh width"),
                        calfWidth = value("Calf width"),
                        muscularity = value("Muscle mass (0–1)"),
                        bodyFat = value("Body fat (0–1)")
                    )
                }.onSuccess(onApply).onFailure { error = it.message ?: "Invalid body proportions" }
            }) { Text("Apply to 3D model") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
