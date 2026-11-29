package io.github.ptitjes.lava.core.foundation.storage

import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

val LavaDatabaseTest by testSuite {

    test("DDL and CRUD operations on in-memory database") {
        val db = TestDatabaseFactory.openInMemoryDatabase()
        try {
            db.withConnection { conn ->
                conn.execSQL("CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT NOT NULL)")
                conn.prepare("INSERT INTO users (id, name) VALUES (?, ?)").use { stmt ->
                    stmt.bindLong(1, 1L)
                    stmt.bindText(2, "Alice")
                    stmt.step()
                }
                conn.prepare("INSERT INTO users (id, name) VALUES (?, ?)").use { stmt ->
                    stmt.bindLong(1, 2L)
                    stmt.bindText(2, "Bob")
                    stmt.step()
                }

                val users = mutableListOf<Pair<Long, String>>()
                conn.prepare("SELECT id, name FROM users ORDER BY id").use { stmt ->
                    while (stmt.step()) {
                        users.add(stmt.getLong(0) to stmt.getText(1))
                    }
                }
                assertEquals(listOf(1L to "Alice", 2L to "Bob"), users)

                // Update
                conn.prepare("UPDATE users SET name = ? WHERE id = ?").use { stmt ->
                    stmt.bindText(1, "Alice Cooper")
                    stmt.bindLong(2, 1L)
                    stmt.step()
                }

                // Delete
                conn.prepare("DELETE FROM users WHERE id = ?").use { stmt ->
                    stmt.bindLong(1, 2L)
                    stmt.step()
                }

                val remaining = mutableListOf<Pair<Long, String>>()
                conn.prepare("SELECT id, name FROM users").use { stmt ->
                    while (stmt.step()) {
                        remaining.add(stmt.getLong(0) to stmt.getText(1))
                    }
                }
                assertEquals(listOf(1L to "Alice Cooper"), remaining)
            }
        } finally {
            db.close()
        }
    }

    test("Transaction commits on success") {
        val db = TestDatabaseFactory.openInMemoryDatabase()
        try {
            db.withConnection { conn ->
                conn.execSQL("CREATE TABLE items (key TEXT PRIMARY KEY, value TEXT)")
            }

            db.transaction { conn ->
                conn.prepare("INSERT INTO items (key, value) VALUES (?, ?)").use { stmt ->
                    stmt.bindText(1, "k1")
                    stmt.bindText(2, "v1")
                    stmt.step()
                }
                conn.prepare("INSERT INTO items (key, value) VALUES (?, ?)").use { stmt ->
                    stmt.bindText(1, "k2")
                    stmt.bindText(2, "v2")
                    stmt.step()
                }
            }

            db.withConnection { conn ->
                val count = conn.prepare("SELECT COUNT(*) FROM items").use { stmt ->
                    if (stmt.step()) stmt.getLong(0) else 0L
                }
                assertEquals(2L, count)
            }
        } finally {
            db.close()
        }
    }

    test("Transaction rolls back on failure") {
        val db = TestDatabaseFactory.openInMemoryDatabase()
        try {
            db.withConnection { conn ->
                conn.execSQL("CREATE TABLE items (key TEXT PRIMARY KEY, value TEXT)")
                conn.execSQL("INSERT INTO items (key, value) VALUES ('k0', 'v0')")
            }

            assertFailsWith<IllegalStateException> {
                db.transaction { conn ->
                    conn.prepare("INSERT INTO items (key, value) VALUES (?, ?)").use { stmt ->
                        stmt.bindText(1, "k1")
                        stmt.bindText(2, "v1")
                        stmt.step()
                    }
                    error("Transaction aborted intentionally")
                }
            }

            db.withConnection { conn ->
                val keys = mutableListOf<String>()
                conn.prepare("SELECT key FROM items").use { stmt ->
                    while (stmt.step()) {
                        keys.add(stmt.getText(0))
                    }
                }
                assertEquals(listOf("k0"), keys)
            }
        } finally {
            db.close()
        }
    }

    test("FTS5 full-text search indexing and query") {
        val db = TestDatabaseFactory.openInMemoryDatabase()
        try {
            db.withConnection { conn ->
                conn.execSQL("CREATE VIRTUAL TABLE docs USING fts5(title, body)")
                conn.prepare("INSERT INTO docs (title, body) VALUES (?, ?)").use { stmt ->
                    stmt.bindText(1, "Kotlin SQLite")
                    stmt.bindText(2, "Jetpack AndroidX SQLite driver works on all targets with FTS5 compiled in.")
                    stmt.step()
                }
                conn.prepare("INSERT INTO docs (title, body) VALUES (?, ?)").use { stmt ->
                    stmt.bindText(1, "Amper Build Tool")
                    stmt.bindText(2, "Amper is a declarative project configuration tool for Kotlin Multiplatform.")
                    stmt.step()
                }

                val matches = mutableListOf<String>()
                conn.prepare("SELECT title FROM docs WHERE docs MATCH ?").use { stmt ->
                    stmt.bindText(1, "FTS5")
                    while (stmt.step()) {
                        matches.add(stmt.getText(0))
                    }
                }
                assertEquals(listOf("Kotlin SQLite"), matches)

                val amperMatches = mutableListOf<String>()
                conn.prepare("SELECT title FROM docs WHERE docs MATCH ?").use { stmt ->
                    stmt.bindText(1, "Kotlin")
                    while (stmt.step()) {
                        amperMatches.add(stmt.getText(0))
                    }
                }
                assertEquals(listOf("Kotlin SQLite", "Amper Build Tool"), amperMatches)
            }
        } finally {
            db.close()
        }
    }

    test("Persistent temp-file database close, reopen, and cleanup") {
        val tempDb = TestDatabaseFactory.openTempFileDatabase("lava_persist_test_")
        val filePath = Path(tempDb.path)
        try {
            tempDb.database.withConnection { conn ->
                conn.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY, content TEXT)")
                conn.prepare("INSERT INTO notes (id, content) VALUES (?, ?)").use { stmt ->
                    stmt.bindLong(1, 100L)
                    stmt.bindText(2, "Persistent note")
                    stmt.step()
                }
            }

            assertTrue(SystemFileSystem.exists(filePath), "Database file should exist on disk")

            // Reopen database connection to the same file
            val reopenedDb = tempDb.reopenDatabase()
            reopenedDb.withConnection { conn ->
                val notes = mutableListOf<Pair<Long, String>>()
                conn.prepare("SELECT id, content FROM notes").use { stmt ->
                    while (stmt.step()) {
                        notes.add(stmt.getLong(0) to stmt.getText(1))
                    }
                }
                assertEquals(listOf(100L to "Persistent note"), notes)
            }
        } finally {
            tempDb.cleanup()
        }

        assertFalse(SystemFileSystem.exists(filePath), "Database file should be deleted after cleanup")
    }

    test("Calling withConnection on closed database fails") {
        val db = TestDatabaseFactory.openInMemoryDatabase()
        db.close()
        assertFailsWith<IllegalStateException> {
            db.withConnection { }
        }
        assertFailsWith<IllegalStateException> {
            db.transaction { }
        }
    }
}
