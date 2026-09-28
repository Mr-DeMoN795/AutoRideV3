package com.example.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "click_configs")
data class ClickConfig(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val clickInterval: Long = 50L, // Time between clicks in milliseconds
    val clickDuration: Long = 2L,   // Hold duration of the click in milliseconds
    val isMultiTarget: Boolean = false, // Single vs Multi target mode
    val loopCount: Int = 0,          // 0 means infinite loop
    val isActive: Boolean = false     // Flag if currently selected
)

@Entity(
    tableName = "click_targets",
    foreignKeys = [
        ForeignKey(
            entity = ClickConfig::class,
            parentColumns = ["id"],
            childColumns = ["configId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["configId"])]
)
data class ClickTarget(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val configId: Int,
    val x: Int,           // X-coordinate on screen
    val y: Int,           // Y-coordinate on screen
    val clickDelay: Long = 50L, // Delay AFTER this target clicks before moving to next
    val orderIndex: Int   // Execution sequence order
)
