package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.DisplayConnectionType
import com.example.domain.model.DisplayDeviceType
import com.example.domain.model.DisplayLayoutType
import com.example.domain.model.LayoutTemplateKey
import com.example.domain.model.SelectiveDisplayMode

@Entity(
    tableName = "display_layouts",
    indices = [
        Index(value = ["templateKey"]),
        Index(value = ["isBuiltIn"])
    ]
)
data class DisplayLayoutEntity(
    @PrimaryKey
    val layoutId: String,
    val layoutName: String,
    val templateKey: String = LayoutTemplateKey.CUSTOM.name,
    val layoutType: String = DisplayLayoutType.GRID.name,
    val isBuiltIn: Boolean = false,
    val configJson: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "display_devices",
    foreignKeys = [
        ForeignKey(
            entity = DisplayLayoutEntity::class,
            parentColumns = ["layoutId"],
            childColumns = ["assignedLayoutId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["assignedLayoutId"]),
        Index(value = ["connectionStatus"]),
        Index(value = ["lastHeartbeatAt"])
    ]
)
data class DisplayDeviceEntity(
    @PrimaryKey
    val displayId: String,
    val deviceName: String,
    val deviceType: String = DisplayDeviceType.BROWSER_TV.name,
    val connectionType: String = DisplayConnectionType.WEBSOCKET.name,
    val connectionStatus: String = ConnectionStatus.CONNECTED.name,
    val selectedMode: String = SelectiveDisplayMode.FULL_BINGO_SCREEN.name,
    val assignedLayoutId: String? = null,
    val clientIp: String? = null,
    val sessionTokenHash: String,
    val createdAt: Long,
    val lastConnectedAt: Long,
    val lastHeartbeatAt: Long
)

@Entity(
    tableName = "display_settings",
    foreignKeys = [
        ForeignKey(
            entity = DisplayDeviceEntity::class,
            parentColumns = ["displayId"],
            childColumns = ["displayId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class DisplaySettingsEntity(
    @PrimaryKey
    val displayId: String,
    val soundEffectsEnabled: Boolean = true,
    val voiceAnnouncementsEnabled: Boolean = true,
    val backgroundMusicEnabled: Boolean = false,
    val volumeLevel: Float = 0.85f,
    val globeAnimationEnabled: Boolean = true,
    val animationDurationMs: Int = 4500,
    val nearWinAnimationsEnabled: Boolean = true,
    val winnerConfettiEnabled: Boolean = true,
    val recentNumbersCount: Int = 10,
    val maxNearWinEntriesShown: Int = 8,
    val maxRemainingThreshold: Int = 3,
    val lowPerformanceMode: Boolean = false,
    val updatedAt: Long = 0L
)
