package com.skalda.core.database

/**
 * Exact SQLite schema migrations matching Skalda Windows (`Skalda.Core/Storage/Migrations.cs`).
 * `PRAGMA user_version` is 4 for full compatibility with Windows `skalda.db`.
 */
object SchemaMigrations {
    const val LATEST_VERSION = 4

    private val migrations: List<List<String>> = listOf(
        // v1: initial schema
        listOf(
            """
            CREATE TABLE blocks (
              id           TEXT PRIMARY KEY,
              type         TEXT NOT NULL,
              parent_id    TEXT REFERENCES blocks(id),
              page_id      TEXT,
              sort_key     TEXT NOT NULL,
              content      TEXT NOT NULL DEFAULT '[]',
              props        TEXT NOT NULL DEFAULT '{}',
              created_at   INTEGER NOT NULL,
              updated_at   INTEGER NOT NULL,
              deleted_at   INTEGER,
              deleted_root INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
            "CREATE INDEX ix_blocks_parent ON blocks(parent_id, sort_key) WHERE deleted_at IS NULL",
            "CREATE INDEX ix_blocks_page ON blocks(page_id)",
            "CREATE INDEX ix_blocks_trash ON blocks(deleted_at) WHERE deleted_root = 1",
            "CREATE INDEX ix_blocks_children_all ON blocks(parent_id)",
            """
            CREATE TABLE pages (
              id            TEXT PRIMARY KEY REFERENCES blocks(id) ON DELETE CASCADE,
              title         TEXT NOT NULL DEFAULT '',
              icon          TEXT,
              cover         TEXT,
              cover_offset  REAL NOT NULL DEFAULT 0.5,
              font          TEXT NOT NULL DEFAULT 'sans',
              small_text    INTEGER NOT NULL DEFAULT 0,
              full_width    INTEGER NOT NULL DEFAULT 0,
              locked        INTEGER NOT NULL DEFAULT 0,
              favorite_key  TEXT
            )
            """.trimIndent(),
            "CREATE INDEX ix_pages_favorites ON pages(favorite_key) WHERE favorite_key IS NOT NULL",
            """
            CREATE TABLE db_properties (
              id          TEXT PRIMARY KEY,
              database_id TEXT NOT NULL REFERENCES blocks(id) ON DELETE CASCADE,
              name        TEXT NOT NULL,
              type        TEXT NOT NULL,
              config      TEXT NOT NULL DEFAULT '{}',
              sort_key    TEXT NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX ix_db_properties_db ON db_properties(database_id, sort_key)",
            """
            CREATE TABLE db_values (
              page_id     TEXT NOT NULL REFERENCES blocks(id) ON DELETE CASCADE,
              property_id TEXT NOT NULL REFERENCES db_properties(id) ON DELETE CASCADE,
              value       TEXT NOT NULL,
              PRIMARY KEY (page_id, property_id)
            )
            """.trimIndent(),
            "CREATE INDEX ix_db_values_property ON db_values(property_id)",
            """
            CREATE TABLE db_views (
              id          TEXT PRIMARY KEY,
              database_id TEXT NOT NULL REFERENCES blocks(id) ON DELETE CASCADE,
              owner_block TEXT REFERENCES blocks(id) ON DELETE CASCADE,
              name        TEXT NOT NULL,
              type        TEXT NOT NULL,
              config      TEXT NOT NULL DEFAULT '{}',
              sort_key    TEXT NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX ix_db_views_db ON db_views(database_id, sort_key)",
            """
            CREATE TABLE db_templates (
              id          TEXT PRIMARY KEY,
              database_id TEXT NOT NULL REFERENCES blocks(id) ON DELETE CASCADE,
              name        TEXT NOT NULL,
              payload     TEXT NOT NULL,
              is_default  INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
            """
            CREATE TABLE links (
              source_block TEXT NOT NULL REFERENCES blocks(id) ON DELETE CASCADE,
              source_page  TEXT NOT NULL,
              target_page  TEXT NOT NULL,
              PRIMARY KEY (source_block, target_page)
            )
            """.trimIndent(),
            "CREATE INDEX ix_links_target ON links(target_page)",
            """
            CREATE TABLE assets (
              hash          TEXT PRIMARY KEY,
              ext           TEXT NOT NULL,
              mime          TEXT NOT NULL,
              size          INTEGER NOT NULL,
              original_name TEXT NOT NULL,
              created_at    INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE snapshots (
              id         TEXT PRIMARY KEY,
              page_id    TEXT NOT NULL REFERENCES blocks(id) ON DELETE CASCADE,
              created_at INTEGER NOT NULL,
              reason     TEXT NOT NULL,
              payload    BLOB NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX ix_snapshots_page ON snapshots(page_id, created_at DESC)",
            """
            CREATE VIRTUAL TABLE search USING fts5(
              page_id UNINDEXED, block_id UNINDEXED, title, body, deleted UNINDEXED,
              tokenize = 'unicode61 remove_diacritics 2'
            )
            """.trimIndent()
        ),
        // v2: comments and revision log
        listOf(
            """
            CREATE TABLE comment_threads (
              id           TEXT PRIMARY KEY,
              page_id      TEXT NOT NULL,
              block_id     TEXT NOT NULL,
              start_offset INTEGER,
              end_offset   INTEGER,
              quoted_text  TEXT,
              status       TEXT NOT NULL DEFAULT 'open',
              detached     INTEGER NOT NULL DEFAULT 0,
              created_at   INTEGER NOT NULL,
              resolved_at  INTEGER,
              resolved_by  TEXT
            )
            """.trimIndent(),
            "CREATE INDEX ix_threads_page ON comment_threads(page_id, created_at)",
            "CREATE INDEX ix_threads_block ON comment_threads(block_id)",
            """
            CREATE TABLE comments (
              id            TEXT PRIMARY KEY,
              thread_id     TEXT NOT NULL REFERENCES comment_threads(id) ON DELETE CASCADE,
              parent_id     TEXT,
              author_id     TEXT NOT NULL,
              author_name   TEXT NOT NULL,
              author_domain TEXT,
              body          TEXT NOT NULL,
              created_at    INTEGER NOT NULL,
              edited_at     INTEGER,
              deleted       INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
            "CREATE INDEX ix_comments_thread ON comments(thread_id, created_at)",
            """
            CREATE TABLE comment_reactions (
              comment_id  TEXT NOT NULL REFERENCES comments(id) ON DELETE CASCADE,
              author_id   TEXT NOT NULL,
              author_name TEXT NOT NULL,
              emoji       TEXT NOT NULL,
              PRIMARY KEY (comment_id, author_id, emoji)
            )
            """.trimIndent(),
            """
            CREATE TABLE revisions (
              id            TEXT PRIMARY KEY,
              page_id       TEXT,
              block_id      TEXT,
              action        TEXT NOT NULL,
              author_id     TEXT NOT NULL,
              author_name   TEXT NOT NULL,
              author_domain TEXT,
              author_key    TEXT,
              timestamp     INTEGER NOT NULL,
              group_start   INTEGER NOT NULL,
              previous_json TEXT,
              new_json      TEXT,
              signature     TEXT
            )
            """.trimIndent(),
            "CREATE INDEX ix_revisions_page ON revisions(page_id, timestamp)",
            "CREATE INDEX ix_revisions_block ON revisions(block_id, timestamp)"
        ),
        // v3: per-page background color
        listOf("ALTER TABLE pages ADD COLUMN background TEXT"),
        // v4: heading spacing per page
        listOf("ALTER TABLE pages ADD COLUMN heading_spacing TEXT")
    )

    fun apply(driver: SkaldaSqlDriver): Int {
        val current = (driver.scalarLong("PRAGMA user_version") ?: 0L).toInt()
        if (current > LATEST_VERSION) {
            throw IllegalStateException(
                "Vault uses schema version $current, but this version of Skalda supports up to $LATEST_VERSION."
            )
        }
        for (v in (current + 1)..LATEST_VERSION) {
            driver.inTransaction {
                for (stmt in migrations[v - 1]) {
                    driver.exec(stmt)
                }
                driver.exec("PRAGMA user_version = $v")
            }
        }
        return LATEST_VERSION
    }
}
