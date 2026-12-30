package com.pageport.notes.data.local

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.pageport.notes.core.LocalFolder
import com.pageport.notes.core.LocalNote
import com.pageport.notes.core.ProfileInfo
import com.pageport.notes.data.ProfileStore

/** Tiny SQLite store for notes and folders (one database file per profile). */
class NotesDatabase(
  context: Context,
  dbName: String = ProfileStore.databaseName(ProfileInfo.DEFAULT_PROFILE_ID),
) : SQLiteOpenHelper(context, dbName, null, 10) {

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE notes (
        id TEXT PRIMARY KEY NOT NULL,
        title TEXT NOT NULL,
        body TEXT NOT NULL,
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL,
        deleted INTEGER NOT NULL DEFAULT 0,
        dirty INTEGER NOT NULL DEFAULT 1,
        drive_file_id TEXT,
        remote_modified_at INTEGER,
        synced_hash TEXT,
        remote_text_hash TEXT,
        folder TEXT NOT NULL DEFAULT '',
        tags TEXT NOT NULL DEFAULT '',
        status TEXT NOT NULL DEFAULT ''
      )
      """.trimIndent()
    )
    createFoldersTable(db)
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    if (oldVersion < 2) {
      db.execSQL("ALTER TABLE notes ADD COLUMN synced_hash TEXT")
    }
    if (oldVersion < 3) {
      db.execSQL("ALTER TABLE notes ADD COLUMN remote_text_hash TEXT")
    }
    if (oldVersion < 4) {
      db.execSQL("ALTER TABLE notes ADD COLUMN folder TEXT NOT NULL DEFAULT ''")
    }
    if (oldVersion < 5) {
      createFoldersTable(db)
    } else if (oldVersion < 6) {
      db.execSQL("ALTER TABLE folders ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
    }
    if (oldVersion < 7) {
      db.execSQL("ALTER TABLE notes ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
    }
    // Databases older than 5 create the folders table with the column already included.
    if (oldVersion in 5..7) {
      db.execSQL("ALTER TABLE folders ADD COLUMN moved_from TEXT")
    }
    if (oldVersion < 9) {
      db.execSQL("ALTER TABLE notes ADD COLUMN status TEXT NOT NULL DEFAULT ''")
    }
    if (oldVersion < 10) {
      // Notes synced by versions that did not know about the task status field recorded the
      // remote modifiedTime without reading `status:`. Clear the remote timestamp of clean notes
      // so the next sync downloads them once again and recovers their status from Drive.
      db.execSQL("UPDATE notes SET remote_modified_at = NULL WHERE dirty = 0 AND deleted = 0")
    }
  }

  private fun createFoldersTable(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS folders (
        path TEXT PRIMARY KEY NOT NULL,
        synced INTEGER NOT NULL DEFAULT 0,
        deleted INTEGER NOT NULL DEFAULT 0,
        moved_from TEXT
      )
      """.trimIndent()
    )
  }

  fun readFolders(): List<LocalFolder> {
    val result = ArrayList<LocalFolder>()
    readableDatabase.query("folders", arrayOf("path", "synced", "deleted", "moved_from"), null, null, null, null, "path ASC").use { c ->
      while (c.moveToNext()) {
        val path = c.getString(0)
        if (path.isNotEmpty()) {
          result +=
            LocalFolder(
              path = path,
              synced = c.getInt(1) != 0,
              deleted = c.getInt(2) != 0,
              movedFrom = if (c.isNull(3)) null else c.getString(3),
            )
        }
      }
    }
    return result
  }

  fun upsertFolder(folder: LocalFolder) {
    val values = ContentValues().apply {
      put("path", folder.path)
      put("synced", if (folder.synced) 1 else 0)
      put("deleted", if (folder.deleted) 1 else 0)
      put("moved_from", folder.movedFrom)
    }
    writableDatabase.insertWithOnConflict("folders", null, values, SQLiteDatabase.CONFLICT_REPLACE)
  }

  fun findFolder(path: String): LocalFolder? {
    readableDatabase.query("folders", arrayOf("path", "synced", "deleted", "moved_from"), "path = ?", arrayOf(path), null, null, null).use { c ->
      return if (c.moveToFirst()) {
        LocalFolder(
          path = c.getString(0),
          synced = c.getInt(1) != 0,
          deleted = c.getInt(2) != 0,
          movedFrom = if (c.isNull(3)) null else c.getString(3),
        )
      } else {
        null
      }
    }
  }

  fun deleteFolder(path: String) {
    writableDatabase.delete("folders", "path = ?", arrayOf(path))
  }

  fun readAll(): List<LocalNote> {
    val result = ArrayList<LocalNote>()
    readableDatabase.query(TABLE, null, null, null, null, null, "updated_at DESC").use { c ->
      while (c.moveToNext()) result += c.toNote()
    }
    return result
  }

  fun find(id: String): LocalNote? {
    readableDatabase.query(TABLE, null, "id = ?", arrayOf(id), null, null, null).use { c ->
      return if (c.moveToFirst()) c.toNote() else null
    }
  }

  fun upsert(note: LocalNote) {
    val values =
      ContentValues().apply {
        put("id", note.id)
        put("title", note.title)
        put("body", note.body)
        put("created_at", note.createdAt)
        put("updated_at", note.updatedAt)
        put("deleted", if (note.deleted) 1 else 0)
        put("dirty", if (note.dirty) 1 else 0)
        put("drive_file_id", note.driveFileId)
        put("remote_modified_at", note.remoteModifiedAt)
        put("synced_hash", note.syncedHash)
        put("remote_text_hash", note.remoteTextHash)
        put("folder", note.folder)
        put("tags", note.tags.joinToString(","))
        put("status", note.status)
      }
    writableDatabase.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_REPLACE)
  }

  fun delete(id: String) {
    writableDatabase.delete(TABLE, "id = ?", arrayOf(id))
  }

  private fun Cursor.toNote(): LocalNote =
    LocalNote(
      id = getString(getColumnIndexOrThrow("id")),
      title = getString(getColumnIndexOrThrow("title")),
      body = getString(getColumnIndexOrThrow("body")),
      createdAt = getLong(getColumnIndexOrThrow("created_at")),
      updatedAt = getLong(getColumnIndexOrThrow("updated_at")),
      deleted = getInt(getColumnIndexOrThrow("deleted")) != 0,
      dirty = getInt(getColumnIndexOrThrow("dirty")) != 0,
      driveFileId = getStringOrNull("drive_file_id"),
      remoteModifiedAt = getLongOrNull("remote_modified_at"),
      syncedHash = getStringOrNull("synced_hash"),
      remoteTextHash = getStringOrNull("remote_text_hash"),
      folder = getStringOrNull("folder") ?: "",
      tags = (getStringOrNull("tags") ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() },
      status = getStringOrNull("status") ?: "",
    )

  private fun Cursor.getStringOrNull(column: String): String? {
    val index = getColumnIndexOrThrow(column)
    return if (isNull(index)) null else getString(index)
  }

  private fun Cursor.getLongOrNull(column: String): Long? {
    val index = getColumnIndexOrThrow(column)
    return if (isNull(index)) null else getLong(index)
  }

  private companion object {
    const val TABLE = "notes"
  }
}
