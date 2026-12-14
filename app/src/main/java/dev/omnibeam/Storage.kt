package dev.omnibeam

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(primaryKeys = ["profile", "name"])
data class Signal(val profile: String, val name: String, val protocol: String, val hz: Int,
                  val address: Long, val command: Long, val raw: String)
@Dao interface Library {
    @Query("SELECT DISTINCT profile FROM Signal WHERE profile LIKE '%' || :query || '%' ORDER BY profile LIMIT 100")
    suspend fun search(query: String): List<String>
    @Query("SELECT name FROM Signal WHERE profile=:profile ORDER BY rowid")
    suspend fun keys(profile: String): List<String>
    @Query("SELECT * FROM Signal WHERE profile=:profile AND name=:key")
    suspend fun signal(profile: String, key: String): Signal
}
@Database(entities = [Signal::class], version = 1, exportSchema = false)
abstract class Catalog : RoomDatabase() { abstract fun library(): Library }

@Entity
data class Device(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String,
                  val room: String, val kind: String, val endpoint: String, val topic: String = "",
                  val power: Boolean = false, val temp: Int = 24, val mode: Int = 0,
                  val fan: Int = 0, val swing: Boolean = false, val position: Long = 0)
@Dao interface Remotes {
    @Query("SELECT * FROM Device ORDER BY room COLLATE NOCASE, position, id")
    fun all(): Flow<List<Device>>
    @Insert suspend fun add(device: Device): Long
    @Update suspend fun update(device: Device)
    @Query("UPDATE Device SET name=:name,room=:room WHERE id=:id")
    suspend fun edit(id: Long, name: String, room: String)
    @Query("SELECT id FROM Device WHERE room = :room ORDER BY position, id")
    suspend fun ids(room: String): List<Long>
    @Query("UPDATE Device SET position=:position WHERE id=:id")
    suspend fun place(id: Long, position: Long)
    @Transaction suspend fun firstInRoom(id: Long, room: String) {
        val members = ids(room)
        if (id in members) (listOf(id) + (members - id)).forEachIndexed { i, member -> place(member,i.toLong()) }
    }
    @Delete suspend fun remove(device: Device)
}
@Database(entities = [Device::class], version = 1, exportSchema = false)
abstract class Home : RoomDatabase() { abstract fun remotes(): Remotes }

class Store(ctx: Context) {
    val home = Room.databaseBuilder(ctx, Home::class.java, "home.db").build()
    val catalog = Room.databaseBuilder(ctx, Catalog::class.java, "signals.db")
        .createFromAsset("catalog.db").build()
}

class OmnibeamApplication : android.app.Application() {
    val store by lazy { Store(this) }
}
