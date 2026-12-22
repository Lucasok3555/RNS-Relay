package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.TcpInterfaceEntity
import com.example.data.model.TransportMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Dao
interface TcpInterfaceDao {
    @Query("SELECT * FROM tcp_interfaces ORDER BY id ASC")
    fun observeAll(): Flow<List<TcpInterfaceEntity>>

    @Query("SELECT * FROM tcp_interfaces ORDER BY id ASC")
    suspend fun getAllOnce(): List<TcpInterfaceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: TcpInterfaceEntity): Long

    @Update
    suspend fun update(entity: TcpInterfaceEntity)

    @Delete
    suspend fun delete(entity: TcpInterfaceEntity)

    @Query("DELETE FROM tcp_interfaces WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE tcp_interfaces SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)
}

@Database(
    entities = [TcpInterfaceEntity::class],
    version = 1,
    exportSchema = false
)
abstract class RelayDatabase : RoomDatabase() {
    abstract fun tcpInterfaceDao(): TcpInterfaceDao

    companion object {
        @Volatile
        private var INSTANCE: RelayDatabase? = null

        fun getInstance(context: Context): RelayDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun buildDatabase(appContext: Context): RelayDatabase {
            return Room.databaseBuilder(
                appContext,
                RelayDatabase::class.java,
                "rns_relay.db"
            )
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        // Seed the default Beleth RNS Hub requested by the user
                        CoroutineScope(Dispatchers.IO).launch {
                            getInstance(appContext).tcpInterfaceDao().insert(
                                TcpInterfaceEntity(
                                    name = "Beleth RNS Hub",
                                    host = "rns.beleth.net",
                                    port = 4242,
                                    mode = TransportMode.FULL.configValue,
                                    enabled = true
                                )
                            )
                        }
                    }
                })
                .build()
        }
    }
}
