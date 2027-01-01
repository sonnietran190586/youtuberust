package com.example.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.example.data.model.AudioEffects
import com.example.data.model.EqualizerConfig
import kotlinx.coroutines.flow.Flow

/** The equalizer chosen for one video, stream or song. Media without a row use the general setting. */
@Entity(tableName = "media_equalizers")
data class MediaEqualizerEntity(@PrimaryKey val mediaKey: String, val enabled: Boolean, val gains: String, val effects: String) {
    @Ignore
    constructor(mediaKey: String, config: EqualizerConfig) :
        this(mediaKey, config.enabled, config.encodeGains(), config.effects.encode())

    val config: EqualizerConfig
        get() = EqualizerConfig(enabled, EqualizerConfig.decodeGains(gains), AudioEffects.decode(effects))
}

@Dao
interface MediaEqualizerDao {
    @Query("SELECT * FROM media_equalizers WHERE mediaKey = :mediaKey")
    fun observe(mediaKey: String): Flow<MediaEqualizerEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(row: MediaEqualizerEntity)

    @Query("DELETE FROM media_equalizers WHERE mediaKey = :mediaKey")
    suspend fun remove(mediaKey: String)
}
