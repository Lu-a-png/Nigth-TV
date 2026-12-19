package tv.own.owntv.core.database

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import tv.own.owntv.core.database.entity.titleKeyOf

/**
 * v61: VOD grouping identity. Movies and series gain `titleKey`, the accent/case/
 * punctuation-folded title ([titleKeyOf]) the reserve-source grouping resolves on:
 * a year-less duplicate block ("9 Cancoes", no `ano:`/no `capa:`) folds into the
 * card carrying the year and poster ("9 Canções", 2004) only when the title has
 * exactly one distinct year in scope, and never into a remake. SQL cannot fold
 * accents (the bundled SQLite has no ICU), so existing rows are filled here from
 * Kotlin, in batches — the [Migration55To56] nameKey pattern. Ids, and the
 * favorites/history/progress pinned to them, do not move; no resync is needed for
 * the grouping to take effect. Last hop, so it carries [OwnTVDatabase.healSchema]
 * (standing rule), which creates the titleKey indexes.
 */
val MIGRATION_60_61 = object : Migration(60, 61) {
    override fun migrate(connection: SQLiteConnection) {
        for (table in listOf("movies", "series")) {
            // Idempotent: a partial upgrade re-runs this hop, and a plain ADD COLUMN
            // would then brick the open with "duplicate column name".
            OwnTVDatabase.addColumnIfMissing(connection, table, "titleKey", "TEXT NOT NULL DEFAULT ''")
            backfillTitleKeys(connection, table)
        }
        OwnTVDatabase.healSchema(connection)
    }
}

private const val TITLE_KEY_BATCH = 1000

/**
 * Fills `titleKey` for every row of [table] that does not carry one yet, one
 * id-ordered batch at a time, one prepared update per batch. A title that folds
 * to "" (punctuation only) is rewritten on a re-run of the hop and stays "" —
 * it never groups, which is the point.
 */
private fun backfillTitleKeys(db: SQLiteConnection, table: String) {
    var lastId = 0L
    while (true) {
        val rows = ArrayList<Pair<Long, String>>(TITLE_KEY_BATCH)
        db.prepare(
            "SELECT `id`, `name` FROM `$table` WHERE `id` > ? AND `titleKey` = '' ORDER BY `id` ASC LIMIT ?",
        ).use { statement ->
            statement.bindLong(1, lastId)
            statement.bindInt(2, TITLE_KEY_BATCH)
            while (statement.step()) rows.add(statement.getLong(0) to statement.getText(1))
        }
        if (rows.isEmpty()) return
        db.prepare("UPDATE `$table` SET `titleKey` = ? WHERE `id` = ?").use { statement ->
            for ((id, name) in rows) {
                statement.bindText(1, titleKeyOf(name))
                statement.bindLong(2, id)
                statement.step()
                statement.reset()
            }
        }
        lastId = rows.last().first
    }
}
