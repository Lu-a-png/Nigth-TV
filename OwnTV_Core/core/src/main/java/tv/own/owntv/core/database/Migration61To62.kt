package tv.own.owntv.core.database

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection

/**
 * v62: franchise/universe collections. Movies and series gain `collections`
 * (Night1 repeatable `colecao:` lines, newline-wrapped names — see
 * encodeCollections), independent of the single genre category. Existing rows
 * start null; the next sync of a list that declares collections fills them
 * (the value rides the content hash only when present, so catalogs without
 * collections do not rewrite). Last hop, so it carries
 * [OwnTVDatabase.healSchema] (standing rule).
 */
val MIGRATION_61_62 = object : Migration(61, 62) {
    override fun migrate(connection: SQLiteConnection) {
        for (table in listOf("movies", "series")) {
            // Idempotent: a partial upgrade re-runs this hop, and a plain ADD COLUMN
            // would then brick the open with "duplicate column name".
            OwnTVDatabase.addColumnIfMissing(connection, table, "collections", "TEXT")
        }
        OwnTVDatabase.healSchema(connection)
    }
}
