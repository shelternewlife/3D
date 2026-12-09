package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class MedicalInfrastructure(val hospitalId: String, val ambulanceIds: List<String>) {
    init { require(hospitalId.isNotBlank() && ambulanceIds.isNotEmpty() && ambulanceIds.distinct().size == ambulanceIds.size) }
}
