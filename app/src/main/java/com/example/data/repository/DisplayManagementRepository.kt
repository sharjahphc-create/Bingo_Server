package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.BingoServerDatabase
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.DisplayDeviceEntity
import com.example.data.local.entity.DisplayLayoutEntity
import com.example.data.local.entity.DisplaySettingsEntity
import com.example.domain.model.ActorType
import com.example.domain.model.BuiltInDisplayLayouts
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.CustomLayoutConfig
import com.example.domain.model.DisplayComponentConfig
import com.example.domain.model.DisplayComponentType
import com.example.domain.model.DisplayConnectionType
import com.example.domain.model.DisplayDeviceType
import com.example.domain.model.DisplayLayoutType
import com.example.domain.model.DisplaySubscriptionCategory
import com.example.domain.model.LayoutTemplateKey
import com.example.domain.model.SelectiveDisplayMode
import com.example.domain.model.TvDisplaySettings
import com.example.security.TokenGenerator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

data class DisplayLayoutRecord(
    val entity: DisplayLayoutEntity,
    val config: CustomLayoutConfig
)

data class ResolvedDisplayState(
    val device: DisplayDeviceEntity,
    val mode: SelectiveDisplayMode,
    val settings: DisplaySettingsEntity,
    val assignedLayout: DisplayLayoutRecord?,
    val subscriptions: Set<DisplaySubscriptionCategory>
)

data class DisplayRegistrationOutcome(
    val resolved: ResolvedDisplayState,
    val rawDisplayToken: String,
    val reconnected: Boolean
)

/**
 * Authoritative Room-backed repository for Multi-TV Selective Display sessions,
 * per-display modes/settings, heartbeats, and reusable custom layout configurations.
 */
class DisplayManagementRepository(
    private val database: BingoServerDatabase,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val displayDao = database.displayDao()
    private val auditLogDao = database.auditLogDao()

    private val layoutJson = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    val layoutsFlow: Flow<List<DisplayLayoutRecord>> = displayDao.observeAllLayouts().map { list ->
        list.map { entity ->
            DisplayLayoutRecord(
                entity = entity,
                config = decodeLayoutConfig(entity.configJson)
            )
        }
    }

    val displaysFlow: Flow<List<ResolvedDisplayState>> = combine(
        displayDao.observeAllDisplays(),
        layoutsFlow,
        displayDao.observeAllDisplaySettings()
    ) { devices, layouts, allSettings ->
        val layoutById = layouts.associateBy { it.entity.layoutId }
        val settingsById = allSettings.associateBy { it.displayId }
        devices.map { device ->
            val mode = SelectiveDisplayMode.fromStored(device.selectedMode)
            val layout = device.assignedLayoutId?.let { layoutById[it] }
            val resolvedMode = if (mode == SelectiveDisplayMode.CUSTOM && layout == null) {
                SelectiveDisplayMode.FULL_BINGO_SCREEN
            } else {
                mode
            }
            val settings = settingsById[device.displayId] ?: defaultSettingsEntity(device.displayId, TvDisplaySettings(), device.createdAt)
            ResolvedDisplayState(
                device = device,
                mode = resolvedMode,
                settings = settings,
                assignedLayout = layout,
                subscriptions = BuiltInDisplayLayouts.subscriptionsForDisplay(resolvedMode, layout?.config)
            )
        }
    }

    suspend fun ensureBuiltInLayouts() {
        val now = clock()
        val entities = BuiltInDisplayLayouts.allTemplates.map { seed ->
            DisplayLayoutEntity(
                layoutId = seed.layoutId,
                layoutName = seed.layoutName,
                templateKey = seed.templateKey.name,
                layoutType = seed.layoutType.name,
                isBuiltIn = true,
                configJson = encodeLayoutConfig(seed.config),
                createdAt = now,
                updatedAt = now
            )
        }
        displayDao.insertLayoutsIgnore(entities)
    }

    suspend fun markAllDisplaysDisconnectedOnRestart() {
        ensureBuiltInLayouts()
        displayDao.markAllDisplaysDisconnected()
    }

    suspend fun listLayouts(): List<DisplayLayoutRecord> {
        ensureBuiltInLayouts()
        return displayDao.getAllLayouts().map { entity ->
            DisplayLayoutRecord(entity = entity, config = decodeLayoutConfig(entity.configJson))
        }
    }

    suspend fun getLayout(layoutId: String): DisplayLayoutRecord? {
        ensureBuiltInLayouts()
        val entity = displayDao.getLayoutById(layoutId) ?: return null
        return DisplayLayoutRecord(entity = entity, config = decodeLayoutConfig(entity.configJson))
    }

    suspend fun listDisplays(): List<ResolvedDisplayState> {
        ensureBuiltInLayouts()
        val layouts = displayDao.getAllLayouts().associateBy { it.layoutId }
        val settingsById = displayDao.getAllDisplaySettings().associateBy { it.displayId }
        return displayDao.getAllDisplays().map { device ->
            resolveDevice(device, layouts, settingsById)
        }
    }

    suspend fun getDisplay(displayId: String): ResolvedDisplayState? {
        ensureBuiltInLayouts()
        val device = displayDao.getDisplayById(displayId) ?: return null
        val layout = device.assignedLayoutId?.let { displayDao.getLayoutById(it) }
        val settings = displayDao.getSettingsForDisplay(displayId)
            ?: defaultSettingsEntity(displayId, TvDisplaySettings(), device.createdAt)
        return resolveSingleDevice(device, layout, settings)
    }

    suspend fun createOrGetPreconfiguredDisplay(
        deviceName: String,
        deviceType: DisplayDeviceType = DisplayDeviceType.BROWSER_TV,
        initialMode: SelectiveDisplayMode = SelectiveDisplayMode.FULL_BINGO_SCREEN,
        layoutId: String? = null,
        defaults: TvDisplaySettings = TvDisplaySettings()
    ): ResolvedDisplayState = database.withTransaction {
        ensureBuiltInLayouts()
        val now = clock()
        val count = displayDao.countDisplays()
        val displayId = "tv_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val resolvedName = sanitizeDeviceName(deviceName, fallback = "TV Display ${count + 1}")
        val validLayout = layoutId?.let { displayDao.getLayoutById(it) }
        val effectiveMode = if (initialMode == SelectiveDisplayMode.CUSTOM && validLayout == null) {
            SelectiveDisplayMode.FULL_BINGO_SCREEN
        } else {
            initialMode
        }
        val rawToken = TokenGenerator.generateOpaqueToken()
        val entity = DisplayDeviceEntity(
            displayId = displayId,
            deviceName = resolvedName,
            deviceType = deviceType.name,
            connectionType = DisplayConnectionType.LOCAL_URL.name,
            connectionStatus = ConnectionStatus.DISCONNECTED.name,
            selectedMode = effectiveMode.name,
            assignedLayoutId = if (effectiveMode == SelectiveDisplayMode.CUSTOM) validLayout?.layoutId else null,
            clientIp = null,
            sessionTokenHash = TokenGenerator.sha256Hex(rawToken),
            createdAt = now,
            lastConnectedAt = 0L,
            lastHeartbeatAt = 0L
        )
        displayDao.upsertDisplay(entity)
        val settings = defaultSettingsEntity(displayId, defaults, now)
        displayDao.upsertDisplaySettings(settings)
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = ActorType.ADMIN.name,
                action = "DISPLAY_SLOT_CREATED",
                targetType = "DISPLAY",
                targetId = displayId,
                details = "Created TV slot '$resolvedName' in ${effectiveMode.name} mode"
            )
        )
        resolveSingleDevice(entity, validLayout, settings)
    }

    suspend fun registerOrReconnectDisplay(
        requestedDisplayId: String? = null,
        providedToken: String? = null,
        deviceName: String? = null,
        deviceType: DisplayDeviceType = DisplayDeviceType.BROWSER_TV,
        connectionType: DisplayConnectionType = DisplayConnectionType.WEBSOCKET,
        clientIp: String? = null,
        preferredMode: SelectiveDisplayMode? = null,
        defaults: TvDisplaySettings = TvDisplaySettings()
    ): DisplayRegistrationOutcome = database.withTransaction {
        ensureBuiltInLayouts()
        val now = clock()
        val cleanId = requestedDisplayId?.trim()?.takeIf { it.isNotBlank() && it.length <= 64 && it.matches(DISPLAY_ID_REGEX) }
        val existing = cleanId?.let { displayDao.getDisplayById(it) }

        if (existing != null) {
            val tokenMatches = !providedToken.isNullOrBlank() &&
                TokenGenerator.sha256Hex(providedToken.trim()) == existing.sessionTokenHash
            val sameIp = !clientIp.isNullOrBlank() && (existing.clientIp == null || existing.clientIp == clientIp)
            val isDisconnected = existing.connectionStatus != ConnectionStatus.CONNECTED.name
            val allowReconnect = tokenMatches || isDisconnected || sameIp

            if (allowReconnect) {
                val rawToken = if (tokenMatches) providedToken.trim() else TokenGenerator.generateOpaqueToken()
                val newHash = if (tokenMatches) existing.sessionTokenHash else TokenGenerator.sha256Hex(rawToken)
                val updatedName = if (!deviceName.isNullOrBlank() && existing.deviceName.startsWith("TV Display")) {
                    sanitizeDeviceName(deviceName, existing.deviceName)
                } else {
                    existing.deviceName
                }
                val updated = existing.copy(
                    deviceName = updatedName,
                    deviceType = deviceType.name,
                    connectionType = connectionType.name,
                    connectionStatus = ConnectionStatus.CONNECTED.name,
                    clientIp = clientIp ?: existing.clientIp,
                    sessionTokenHash = newHash,
                    lastConnectedAt = now,
                    lastHeartbeatAt = now
                )
                displayDao.upsertDisplay(updated)
                val settings = displayDao.getSettingsForDisplay(updated.displayId)
                    ?: defaultSettingsEntity(updated.displayId, defaults, now).also {
                        displayDao.upsertDisplaySettings(it)
                    }
                val layout = updated.assignedLayoutId?.let { displayDao.getLayoutById(it) }
                auditLogDao.insert(
                    AuditLogEntity(
                        timestamp = now,
                        actorType = ActorType.SYSTEM.name,
                        actorId = updated.displayId,
                        action = "DISPLAY_RECONNECTED",
                        targetType = "DISPLAY",
                        targetId = updated.displayId,
                        details = "Reconnected '${updated.deviceName}' (mode=${updated.selectedMode})",
                        clientIp = clientIp
                    )
                )
                return@withTransaction DisplayRegistrationOutcome(
                    resolved = resolveSingleDevice(updated, layout, settings),
                    rawDisplayToken = rawToken,
                    reconnected = true
                )
            }
        }

        val count = displayDao.countDisplays()
        val displayId = if (cleanId != null && existing == null) {
            cleanId
        } else {
            "tv_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        }
        val finalName = sanitizeDeviceName(deviceName, "TV Display ${count + 1}")
        val rawToken = TokenGenerator.generateOpaqueToken()
        val initialMode = preferredMode ?: SelectiveDisplayMode.FULL_BINGO_SCREEN
        val effectiveMode = if (initialMode == SelectiveDisplayMode.CUSTOM) {
            SelectiveDisplayMode.FULL_BINGO_SCREEN
        } else {
            initialMode
        }
        val created = DisplayDeviceEntity(
            displayId = displayId,
            deviceName = finalName,
            deviceType = deviceType.name,
            connectionType = connectionType.name,
            connectionStatus = ConnectionStatus.CONNECTED.name,
            selectedMode = effectiveMode.name,
            assignedLayoutId = null,
            clientIp = clientIp,
            sessionTokenHash = TokenGenerator.sha256Hex(rawToken),
            createdAt = now,
            lastConnectedAt = now,
            lastHeartbeatAt = now
        )
        displayDao.upsertDisplay(created)
        val settings = defaultSettingsEntity(displayId, defaults, now)
        displayDao.upsertDisplaySettings(settings)
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = ActorType.SYSTEM.name,
                actorId = displayId,
                action = "DISPLAY_REGISTERED",
                targetType = "DISPLAY",
                targetId = displayId,
                details = "Registered new display '$finalName' (type=${deviceType.name}, mode=${effectiveMode.name})",
                clientIp = clientIp
            )
        )
        DisplayRegistrationOutcome(
            resolved = resolveSingleDevice(created, null, settings),
            rawDisplayToken = rawToken,
            reconnected = false
        )
    }

    suspend fun authenticateDisplayToken(displayId: String, token: String?): DisplayDeviceEntity? {
        if (token.isNullOrBlank()) return null
        val device = displayDao.getDisplayById(displayId) ?: return null
        val providedHash = TokenGenerator.sha256Hex(token.trim())
        return if (providedHash == device.sessionTokenHash) device else null
    }

    suspend fun touchDisplayHeartbeat(displayId: String, clientIp: String? = null): Boolean {
        val device = displayDao.getDisplayById(displayId) ?: return false
        displayDao.updateDisplayConnection(
            displayId = displayId,
            status = ConnectionStatus.CONNECTED.name,
            heartbeatAt = clock(),
            clientIp = clientIp ?: device.clientIp
        )
        return true
    }

    suspend fun markDisplayDisconnected(displayId: String) {
        val device = displayDao.getDisplayById(displayId) ?: return
        displayDao.updateDisplayConnection(
            displayId = displayId,
            status = ConnectionStatus.DISCONNECTED.name,
            heartbeatAt = clock(),
            clientIp = device.clientIp
        )
    }

    suspend fun sweepStaleDisplays(staleTimeoutMs: Long = DEFAULT_STALE_TIMEOUT_MS): Int {
        val threshold = clock() - staleTimeoutMs
        return displayDao.markStaleDisplaysDisconnected(threshold)
    }

    suspend fun updateDisplayMode(
        displayId: String,
        mode: SelectiveDisplayMode,
        layoutId: String? = null,
        clientIp: String? = null
    ): ResolvedDisplayState? = database.withTransaction {
        ensureBuiltInLayouts()
        val existing = displayDao.getDisplayById(displayId) ?: return@withTransaction null
        val resolvedLayout = when {
            !layoutId.isNullOrBlank() -> displayDao.getLayoutById(layoutId)
            mode == SelectiveDisplayMode.CUSTOM -> {
                existing.assignedLayoutId?.let { displayDao.getLayoutById(it) }
                    ?: displayDao.getLayoutById(BuiltInDisplayLayouts.LAYOUT_ENTERTAINMENT)
            }
            else -> null
        }
        val effectiveMode = if (mode == SelectiveDisplayMode.CUSTOM && resolvedLayout == null) {
            SelectiveDisplayMode.FULL_BINGO_SCREEN
        } else {
            mode
        }
        val effectiveLayoutId = if (effectiveMode == SelectiveDisplayMode.CUSTOM) resolvedLayout?.layoutId else null
        displayDao.updateDisplayModeAndLayout(
            displayId = displayId,
            mode = effectiveMode.name,
            layoutId = effectiveLayoutId
        )
        val updated = existing.copy(
            selectedMode = effectiveMode.name,
            assignedLayoutId = effectiveLayoutId
        )
        val settings = displayDao.getSettingsForDisplay(displayId)
            ?: defaultSettingsEntity(displayId, TvDisplaySettings(), existing.createdAt)
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = clock(),
                actorType = ActorType.ADMIN.name,
                action = "DISPLAY_MODE_CHANGED",
                targetType = "DISPLAY",
                targetId = displayId,
                details = "Switched '${existing.deviceName}' to ${effectiveMode.name}" +
                    (resolvedLayout?.let { " (layout=${it.layoutName})" } ?: ""),
                clientIp = clientIp
            )
        )
        resolveSingleDevice(updated, resolvedLayout, settings)
    }

    suspend fun assignLayoutToDisplay(
        displayId: String,
        layoutId: String,
        clientIp: String? = null
    ): ResolvedDisplayState? = updateDisplayMode(
        displayId = displayId,
        mode = SelectiveDisplayMode.CUSTOM,
        layoutId = layoutId,
        clientIp = clientIp
    )

    suspend fun renameDisplay(displayId: String, newName: String): ResolvedDisplayState? = database.withTransaction {
        val existing = displayDao.getDisplayById(displayId) ?: return@withTransaction null
        val sanitized = sanitizeDeviceName(newName, existing.deviceName)
        displayDao.renameDisplay(displayId, sanitized)
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = clock(),
                actorType = ActorType.ADMIN.name,
                action = "DISPLAY_RENAMED",
                targetType = "DISPLAY",
                targetId = displayId,
                details = "Renamed '${existing.deviceName}' -> '$sanitized'"
            )
        )
        getDisplay(displayId)
    }

    suspend fun updateDisplaySettings(
        displayId: String,
        transform: (DisplaySettingsEntity) -> DisplaySettingsEntity
    ): ResolvedDisplayState? = database.withTransaction {
        val device = displayDao.getDisplayById(displayId) ?: return@withTransaction null
        val current = displayDao.getSettingsForDisplay(displayId)
            ?: defaultSettingsEntity(displayId, TvDisplaySettings(), device.createdAt)
        val normalized = normalizeSettings(transform(current).copy(displayId = displayId, updatedAt = clock()))
        displayDao.upsertDisplaySettings(normalized)
        val layout = device.assignedLayoutId?.let { displayDao.getLayoutById(it) }
        resolveSingleDevice(device, layout, normalized)
    }

    suspend fun deleteDisplay(displayId: String, clientIp: String? = null): Boolean = database.withTransaction {
        val existing = displayDao.getDisplayById(displayId) ?: return@withTransaction false
        displayDao.deleteDisplay(displayId)
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = clock(),
                actorType = ActorType.ADMIN.name,
                action = "DISPLAY_REMOVED",
                targetType = "DISPLAY",
                targetId = displayId,
                details = "Disconnected and removed display '${existing.deviceName}'",
                clientIp = clientIp
            )
        )
        true
    }

    suspend fun saveCustomLayout(
        layoutId: String? = null,
        layoutName: String,
        templateKey: LayoutTemplateKey = LayoutTemplateKey.CUSTOM,
        config: CustomLayoutConfig,
        clientIp: String? = null
    ): DisplayLayoutRecord = database.withTransaction {
        ensureBuiltInLayouts()
        val now = clock()
        val existing = layoutId?.let { displayDao.getLayoutById(it) }
        if (existing != null && existing.isBuiltIn) {
            // Built-in templates stay untouched; cloning into a new custom layout instead
            val clonedId = "layout_${UUID.randomUUID().toString().replace("-", "").take(10)}"
            val cleanName = sanitizeLayoutName(layoutName, "Custom ${existing.layoutName}")
            val normConfig = config.normalized()
            val entity = DisplayLayoutEntity(
                layoutId = clonedId,
                layoutName = cleanName,
                templateKey = LayoutTemplateKey.CUSTOM.name,
                layoutType = normConfig.layoutType.name,
                isBuiltIn = false,
                configJson = encodeLayoutConfig(normConfig),
                createdAt = now,
                updatedAt = now
            )
            displayDao.upsertLayout(entity)
            return@withTransaction DisplayLayoutRecord(entity, normConfig)
        }

        val targetId = existing?.layoutId ?: "layout_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val cleanName = sanitizeLayoutName(layoutName, "Custom Layout")
        val normConfig = config.normalized()
        val entity = DisplayLayoutEntity(
            layoutId = targetId,
            layoutName = cleanName,
            templateKey = templateKey.name,
            layoutType = normConfig.layoutType.name,
            isBuiltIn = false,
            configJson = encodeLayoutConfig(normConfig),
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        displayDao.upsertLayout(entity)
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = ActorType.ADMIN.name,
                action = if (existing == null) "DISPLAY_LAYOUT_CREATED" else "DISPLAY_LAYOUT_UPDATED",
                targetType = "DISPLAY_LAYOUT",
                targetId = targetId,
                details = "Saved display layout '$cleanName' (${normConfig.layoutType.name}, ${normConfig.enabledComponents().size} components)",
                clientIp = clientIp
            )
        )
        DisplayLayoutRecord(entity, normConfig)
    }

    suspend fun deleteCustomLayout(layoutId: String, clientIp: String? = null): List<String> = database.withTransaction {
        val existing = displayDao.getLayoutById(layoutId)
        if (existing == null || existing.isBuiltIn) return@withTransaction emptyList()
        val affectedDisplays = displayDao.getAllDisplays()
            .filter { it.assignedLayoutId == layoutId }
        affectedDisplays.forEach { d ->
            displayDao.updateDisplayModeAndLayout(
                displayId = d.displayId,
                mode = SelectiveDisplayMode.FULL_BINGO_SCREEN.name,
                layoutId = null
            )
        }
        val deleted = displayDao.deleteCustomLayout(layoutId)
        if (deleted > 0) {
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = clock(),
                    actorType = ActorType.ADMIN.name,
                    action = "DISPLAY_LAYOUT_DELETED",
                    targetType = "DISPLAY_LAYOUT",
                    targetId = layoutId,
                    details = "Deleted custom layout '${existing.layoutName}'",
                    clientIp = clientIp
                )
            )
        }
        affectedDisplays.map { it.displayId }
    }

    fun decodeLayoutConfig(rawJson: String): CustomLayoutConfig {
        return runCatching {
            layoutJson.decodeFromString<CustomLayoutConfig>(rawJson).normalized()
        }.getOrElse {
            BuiltInDisplayLayouts.allTemplates.first().config
        }
    }

    fun encodeLayoutConfig(config: CustomLayoutConfig): String =
        layoutJson.encodeToString(config.normalized())

    private fun resolveDevice(
        device: DisplayDeviceEntity,
        layoutsById: Map<String, DisplayLayoutEntity>,
        settingsById: Map<String, DisplaySettingsEntity>
    ): ResolvedDisplayState {
        val layout = device.assignedLayoutId?.let { layoutsById[it] }
        val settings = settingsById[device.displayId]
            ?: defaultSettingsEntity(device.displayId, TvDisplaySettings(), device.createdAt)
        return resolveSingleDevice(device, layout, settings)
    }

    private fun resolveSingleDevice(
        device: DisplayDeviceEntity,
        layoutEntity: DisplayLayoutEntity?,
        settings: DisplaySettingsEntity
    ): ResolvedDisplayState {
        val parsedMode = SelectiveDisplayMode.fromStored(device.selectedMode)
        val layoutRecord = layoutEntity?.let { DisplayLayoutRecord(it, decodeLayoutConfig(it.configJson)) }
        val effectiveMode = if (parsedMode == SelectiveDisplayMode.CUSTOM && layoutRecord == null) {
            SelectiveDisplayMode.FULL_BINGO_SCREEN
        } else {
            parsedMode
        }
        return ResolvedDisplayState(
            device = device,
            mode = effectiveMode,
            settings = normalizeSettings(settings),
            assignedLayout = layoutRecord,
            subscriptions = BuiltInDisplayLayouts.subscriptionsForDisplay(effectiveMode, layoutRecord?.config)
        )
    }

    private fun normalizeSettings(s: DisplaySettingsEntity): DisplaySettingsEntity = s.copy(
        volumeLevel = s.volumeLevel.coerceIn(0f, 1f),
        animationDurationMs = s.animationDurationMs.coerceIn(1500, 8000),
        recentNumbersCount = s.recentNumbersCount.coerceIn(3, 20),
        maxNearWinEntriesShown = s.maxNearWinEntriesShown.coerceIn(1, 20),
        maxRemainingThreshold = s.maxRemainingThreshold.coerceIn(1, 5)
    )

    private fun defaultSettingsEntity(
        displayId: String,
        defaults: TvDisplaySettings,
        now: Long
    ): DisplaySettingsEntity {
        val norm = defaults.normalized()
        return DisplaySettingsEntity(
            displayId = displayId,
            soundEffectsEnabled = norm.soundEffectsEnabled,
            voiceAnnouncementsEnabled = norm.voiceAnnouncementsEnabled,
            backgroundMusicEnabled = norm.backgroundMusicEnabled,
            volumeLevel = norm.volumeLevel,
            globeAnimationEnabled = norm.globeAnimationEnabled,
            animationDurationMs = norm.animationDurationMs,
            nearWinAnimationsEnabled = norm.nearWinAnimationsEnabled,
            winnerConfettiEnabled = norm.winnerConfettiEnabled,
            recentNumbersCount = 10,
            maxNearWinEntriesShown = norm.maxNearWinEntriesShown,
            maxRemainingThreshold = norm.maxRemainingThreshold,
            lowPerformanceMode = norm.lowPerformanceMode,
            updatedAt = now
        )
    }

    private fun sanitizeDeviceName(raw: String?, fallback: String): String {
        val cleaned = raw?.trim()?.replace(CONTROL_CHARS_REGEX, "")?.take(40).orEmpty()
        return cleaned.ifBlank { fallback }
    }

    private fun sanitizeLayoutName(raw: String?, fallback: String): String {
        val cleaned = raw?.trim()?.replace(CONTROL_CHARS_REGEX, "")?.take(48).orEmpty()
        return cleaned.ifBlank { fallback }
    }

    companion object {
        private val DISPLAY_ID_REGEX = Regex("^[A-Za-z0-9_-]{2,64}$")
        private val CONTROL_CHARS_REGEX = Regex("[\\p{Cntrl}]")
        const val DEFAULT_STALE_TIMEOUT_MS = 60_000L

        fun allComponentsDefaultOrder(): List<DisplayComponentConfig> =
            DisplayComponentType.entries.mapIndexed { idx, type ->
                DisplayComponentConfig(
                    componentType = type,
                    enabled = type == DisplayComponentType.CURRENT_NUMBER ||
                        type == DisplayComponentType.NUMBER_BOARD,
                    order = idx
                )
            }
    }
}
