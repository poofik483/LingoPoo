package com.linguacall.app.data.pool

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * The on-device task pool database. The `tasks` table is column-for-column the web app's D1 table
 * (`migrations/0015_task_pool.sql` + the `model` column of `0016`), in the same column ORDER — that is
 * what lets a `wrangler d1 export` dump of the web database be loaded by simply running its INSERTs
 * (see [TaskPoolImporter]). There is one learner on a device, so `task_seen` keeps its `user_id`
 * column for the sake of the same shape but is only ever written with [LOCAL_USER].
 */
class TaskPoolDb(context: Context) : SQLiteOpenHelper(context.applicationContext, "task_pool.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS tasks (
              id TEXT PRIMARY KEY,
              slot TEXT NOT NULL,
              family TEXT NOT NULL,
              type TEXT NOT NULL,
              cefr TEXT NOT NULL,
              target_lang TEXT NOT NULL,
              expl_lang TEXT NOT NULL,
              skill_tag TEXT,
              summary TEXT NOT NULL,
              body TEXT NOT NULL,
              words INTEGER NOT NULL,
              exact_hash TEXT NOT NULL,
              answer_hash TEXT,
              simhash TEXT NOT NULL,
              b0 INTEGER NOT NULL, b1 INTEGER NOT NULL, b2 INTEGER NOT NULL, b3 INTEGER NOT NULL,
              keywords TEXT NOT NULL,
              source_exam TEXT,
              status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'retired')),
              uses INTEGER NOT NULL DEFAULT 0,
              created_by INTEGER NOT NULL,
              created_at TEXT NOT NULL,
              last_used_at TEXT,
              model TEXT
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_pick ON tasks (slot, cefr, target_lang, expl_lang, status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_exact ON tasks (exact_hash)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_family_created ON tasks (family, created_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_b0 ON tasks (family, b0)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_b1 ON tasks (family, b1)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_b2 ON tasks (family, b2)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_b3 ON tasks (family, b3)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_answer ON tasks (family, answer_hash)")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS task_seen (
              user_id INTEGER NOT NULL,
              task_id TEXT NOT NULL,
              ts TEXT NOT NULL,
              PRIMARY KEY (user_id, task_id)
            )"""
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS task_compositions (
              exam_id TEXT NOT NULL,
              task_id TEXT NOT NULL,
              PRIMARY KEY (exam_id, task_id)
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_task_comp_task ON task_compositions (task_id)")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS task_pool_stats (
              slot TEXT PRIMARY KEY,
              requests INTEGER NOT NULL DEFAULT 0,
              reused_items INTEGER NOT NULL DEFAULT 0,
              generated_items INTEGER NOT NULL DEFAULT 0,
              duplicates INTEGER NOT NULL DEFAULT 0,
              updated_at TEXT NOT NULL
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    companion object {
        /** The only "user" a single-device pool has. */
        const val LOCAL_USER = 0
    }
}
