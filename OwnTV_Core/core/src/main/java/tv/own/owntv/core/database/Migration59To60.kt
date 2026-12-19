package tv.own.owntv.core.database

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * v60: source labels for VOD. A film/episode row gains `sourceLabel` — the
 * label its representative source declares for itself (Night1
 * `fonte: URL | 720p | dub`, or the `audio=` of a `mega://` URL); reserve
 * sources carry theirs inside the v59 `alternateSources` JSON. Existing rows
 * read null until the next resync writes the declared label; ids — and the
 * favorites, history and progress pinned to them — do not move.
 */
val MIGRATION_59_60 = object : Migration(59, 60) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `movies` ADD COLUMN `sourceLabel` TEXT")
        connection.execSQL("ALTER TABLE `episodes` ADD COLUMN `sourceLabel` TEXT")
        OwnTVDatabase.healSchema(connection)
    }
}
