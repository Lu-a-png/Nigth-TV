package tv.own.owntv.core.database

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection

/**
 * v59: reserve sources for VOD. A film/episode row gains `alternateSources`
 * (JSON, see AlternateSource) so a Night1 block's extra `fonte:` lines merge
 * into the representative row instead of becoming duplicate cards. Existing
 * rows keep their ids — favorites, history and progress do not move; the
 * duplicate rows a previous sync wrote are pruned by the next resync, which
 * now emits one row per title.
 */
val MIGRATION_58_59 = object : Migration(58, 59) {
    override fun migrate(connection: SQLiteConnection) {
        // Idempotent: a partial upgrade re-runs this hop, and a plain ADD COLUMN
        // would then brick the open with "duplicate column name".
        OwnTVDatabase.addColumnIfMissing(connection, "movies", "alternateSources", "TEXT")
        OwnTVDatabase.addColumnIfMissing(connection, "episodes", "alternateSources", "TEXT")
        OwnTVDatabase.healSchema(connection)
    }
}
