package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.local.entity.DisplayDeviceEntity
import com.example.data.local.entity.DisplayLayoutEntity
import com.example.data.local.entity.DisplaySettingsEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DisplayDao {

    // --- Display Devices ---

    @Query("SELECT * FROM display_devices ORDER BY createdAt ASC")
    fun observeAllDisplays(): Flow<List<DisplayDeviceEntity>>

    @Query("SELECT * FROM display_devices ORDER BY createdAt ASC")
    suspend fun getAllDisplays(): List<DisplayDeviceEntity>

    @Query("SELECT * FROM display_devices WHERE displayId = :displayId LIMIT 1")
    suspend fun getDisplayById(displayId: String): DisplayDeviceEntity?

    @Query("SELECT COUNT(*) FROM display_devices")
    suspend fun countDisplays(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDisplay(device: DisplayDeviceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDisplays(devices: List<DisplayDeviceEntity>)

    @Update
    suspend fun updateDisplay(device: DisplayDeviceEntity)

    @Query(
        "UPDATE display_devices SET connectionStatus = :status, lastHeartbeatAt = :heartbeatAt, clientIp = COALESCE(:clientIp, clientIp), lastConnectedAt = CASE WHEN :status = 'CONNECTED' THEN :heartbeatAt ELSE lastConnectedAt END WHERE displayId = :displayId"
    )
    suspend fun updateDisplayConnection(
        displayId: String,
        status: String,
        heartbeatAt: Long,
        clientIp: String?
    )

    @Query("UPDATE display_devices SET connectionStatus = 'DISCONNECTED'")
    suspend fun markAllDisplaysDisconnected()

    @Query("UPDATE display_devices SET connectionStatus = 'DISCONNECTED' WHERE connectionStatus = 'CONNECTED' AND lastHeartbeatAt < :staleBefore")
    suspend fun markStaleDisplaysDisconnected(staleBefore: Long): Int

    @Query("UPDATE display_devices SET selectedMode = :mode, assignedLayoutId = :layoutId WHERE displayId = :displayId")
    suspend fun updateDisplayModeAndLayout(displayId: String, mode: String, layoutId: String?)

    @Query("UPDATE display_devices SET deviceName = :deviceName WHERE displayId = :displayId")
    suspend fun renameDisplay(displayId: String, deviceName: String)

    @Query("DELETE FROM display_devices WHERE displayId = :displayId")
    suspend fun deleteDisplay(displayId: String)

    @Query("DELETE FROM display_devices")
    suspend fun deleteAllDisplays()

    // --- Display Layouts ---

    @Query("SELECT * FROM display_layouts ORDER BY isBuiltIn DESC, updatedAt DESC, layoutName ASC")
    fun observeAllLayouts(): Flow<List<DisplayLayoutEntity>>

    @Query("SELECT * FROM display_layouts ORDER BY isBuiltIn DESC, updatedAt DESC, layoutName ASC")
    suspend fun getAllLayouts(): List<DisplayLayoutEntity>

    @Query("SELECT * FROM display_layouts WHERE layoutId = :layoutId LIMIT 1")
    suspend fun getLayoutById(layoutId: String): DisplayLayoutEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLayoutsIgnore(layouts: List<DisplayLayoutEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLayout(layout: DisplayLayoutEntity)

    @Query("DELETE FROM display_layouts WHERE layoutId = :layoutId AND isBuiltIn = 0")
    suspend fun deleteCustomLayout(layoutId: String): Int

    @Query("DELETE FROM display_layouts WHERE isBuiltIn = 0")
    suspend fun deleteAllCustomLayouts()

    // --- Display Settings ---

    @Query("SELECT * FROM display_settings")
    fun observeAllDisplaySettings(): Flow<List<DisplaySettingsEntity>>

    @Query("SELECT * FROM display_settings")
    suspend fun getAllDisplaySettings(): List<DisplaySettingsEntity>

    @Query("SELECT * FROM display_settings WHERE displayId = :displayId LIMIT 1")
    suspend fun getSettingsForDisplay(displayId: String): DisplaySettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDisplaySettings(settings: DisplaySettingsEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDisplaySettingsList(settings: List<DisplaySettingsEntity>)

    @Query("DELETE FROM display_settings")
    suspend fun deleteAllDisplaySettings()
}
