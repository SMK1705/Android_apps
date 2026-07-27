package com.rajasudhan.taskmind.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.rajasudhan.taskmind.data.model.Note
import com.rajasudhan.taskmind.data.model.NoteEmbedding
import com.rajasudhan.taskmind.data.model.RejectedPattern
import com.rajasudhan.taskmind.data.model.Suggestion
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskMindDao {
    // All pending suggestions. Snooze is applied in the ViewModel (against a ticking clock) so a
    // snoozed item auto-resurfaces when its time passes, without needing a table change.
    @Query("SELECT * FROM suggestions WHERE status = 'pending' ORDER BY confidence DESC")
    fun getPendingSuggestions(): Flow<List<Suggestion>>

    @Query("SELECT * FROM suggestions WHERE id = :id")
    suspend fun getSuggestionById(id: Int): Suggestion?

    @Insert
    suspend fun insertSuggestion(suggestion: Suggestion)

    @Update
    suspend fun updateSuggestion(suggestion: Suggestion)

    @Query("SELECT * FROM notes ORDER BY createdDate DESC")
    fun getAllNotes(): Flow<List<Note>>

    // Excludes archived (#125): a batch-archived stale item leaves the active list but is never deleted.
    @Query("SELECT * FROM notes WHERE completed = 0 AND archived = 0 ORDER BY createdDate DESC")
    fun getActiveNotes(): Flow<List<Note>>

    @Query("SELECT * FROM notes WHERE completed = 1 ORDER BY completedDate DESC")
    fun getCompletedNotes(): Flow<List<Note>>

    /** Archived (bankruptcy'd) items (#125) — for the Archived view + restore. Never auto-deleted. */
    @Query("SELECT * FROM notes WHERE archived = 1 ORDER BY createdDate DESC")
    fun getArchivedNotes(): Flow<List<Note>>

    @Query("UPDATE notes SET archived = :archived WHERE id = :id")
    suspend fun updateNoteArchived(id: Int, archived: Boolean)

    /** Free-text search across title/summary/body. Caller passes a wildcarded term, e.g. "%milk%". */
    @Query("SELECT * FROM notes WHERE title LIKE :q OR summary LIKE :q OR body LIKE :q ORDER BY createdDate DESC")
    fun searchNotes(q: String): Flow<List<Note>>

    // Completing a note also ends any active nag chain (nagFiring cleared), so it can't resume on reboot.
    @Query("UPDATE notes SET completed = :completed, completedDate = :date, nagFiring = CASE WHEN :completed THEN 0 ELSE nagFiring END WHERE id = :id")
    suspend fun setNoteCompleted(id: Int, completed: Boolean, date: Long?)

    @Query("UPDATE notes SET checklist = :checklist WHERE id = :id")
    suspend fun updateNoteChecklist(id: Int, checklist: String?)

    @Query("UPDATE notes SET dueDate = :dueDate WHERE id = :id")
    suspend fun updateNoteDueDate(id: Int, dueDate: String)

    @Query("UPDATE notes SET recurrence = :recurrence WHERE id = :id")
    suspend fun updateNoteRecurrence(id: Int, recurrence: String?)

    @Query("UPDATE notes SET recurrenceAnchorDay = :anchor WHERE id = :id")
    suspend fun updateNoteRecurrenceAnchor(id: Int, anchor: Int?)

    /** Completion-based recurrence flag (#124) — set from the note-detail "Repeat from completion" toggle. */
    @Query("UPDATE notes SET repeatFromCompletion = :fromCompletion WHERE id = :id")
    suspend fun updateNoteRepeatFromCompletion(id: Int, fromCompletion: Boolean)

    /** The mirrored calendar event id (#119) — set on approval, cleared to null when the event is deleted. */
    @Query("UPDATE notes SET calendarEventId = :calendarEventId WHERE id = :id")
    suspend fun updateNoteCalendarEventId(id: Int, calendarEventId: Long?)

    @Query("UPDATE notes SET priority = :priority WHERE id = :id")
    suspend fun updateNotePriority(id: Int, priority: String)

    // Turning nag off also ends any active nag chain.
    @Query("UPDATE notes SET nag = :nag, nagFiring = CASE WHEN :nag THEN nagFiring ELSE 0 END WHERE id = :id")
    suspend fun updateNoteNag(id: Int, nag: Boolean)

    /** Marks/clears whether a nag reminder's re-fire chain is currently active (set on fire, cleared on
     *  complete / snooze / nag-off / re-arm), so BootReceiver can resume it after a reboot. */
    @Query("UPDATE notes SET nagFiring = :firing WHERE id = :id")
    suspend fun setNagFiring(id: Int, firing: Boolean)

    /**
     * Flags/clears a "waiting_on" note as awaiting the user's delivery confirmation. Set to the
     * moment the counterparty got in touch; cleared (null) once the user taps Got it / Still waiting.
     */
    @Query("UPDATE notes SET pendingConfirmSince = :since WHERE id = :id")
    suspend fun setPendingConfirm(id: Int, since: Long?)

    @Query("UPDATE notes SET locationLat = :lat, locationLng = :lng, locationRadius = :radius, locationLabel = :label WHERE id = :id")
    suspend fun updateNoteLocation(id: Int, lat: Double?, lng: Double?, radius: Double?, label: String?)

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun getNoteByIdNow(id: Int): Note?

    @Query("SELECT * FROM notes WHERE id = :id")
    fun getNoteById(id: Int): Flow<Note?>

    /** Returns the new row id so an approve can be undone by deleting exactly this note. */
    @Insert
    suspend fun insertNote(note: Note): Long

    /** Bulk insert in a single transaction (Room runs a list @Insert atomically) — all-or-nothing, so a
     *  mid-way failure during a snapshot restore rolls back rather than leaving a partial, dupe-prone set. */
    @Insert
    suspend fun insertNotes(notes: List<Note>): List<Long>

    @Update
    suspend fun updateNote(note: Note)

    @Delete
    suspend fun deleteNote(note: Note)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNoteById(id: Int)

    @Query("DELETE FROM notes")
    suspend fun deleteAllNotes()

    // ---- Semantic embeddings (one vector per note) ----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEmbedding(embedding: NoteEmbedding)

    /** All stored note vectors — loaded on demand for a search or a dedup check, not on every query. */
    @Query("SELECT * FROM note_embeddings")
    suspend fun getAllEmbeddings(): List<NoteEmbedding>

    /**
     * Vectors produced by [embedderId] only. Comparing across embedders is meaningless, so every read
     * for scoring goes through this rather than [getAllEmbeddings] (#316).
     */
    @Query("SELECT * FROM note_embeddings WHERE embedderId = :embedderId")
    suspend fun getAllEmbeddings(embedderId: String): List<NoteEmbedding>

    /** Note ids that already have a vector, so backfill only embeds what's missing. */
    @Query("SELECT noteId FROM note_embeddings")
    suspend fun embeddedNoteIds(): List<Int>

    /**
     * Note ids already embedded BY [embedderId]. A note whose vector came from a different embedder is
     * absent here, so backfill re-indexes it — that's what makes swapping an embedder safe.
     */
    @Query("SELECT noteId FROM note_embeddings WHERE embedderId = :embedderId")
    suspend fun embeddedNoteIds(embedderId: String): List<Int>

    @Query("DELETE FROM suggestions")
    suspend fun deleteAllSuggestions()

    /** One-shot snapshot of all notes (for export). */
    @Query("SELECT * FROM notes ORDER BY createdDate DESC")
    suspend fun getNotesList(): List<Note>

    /**
     * Active reminder notes that carry a date and time — exactly the set that owns an exact alarm
     * (the approver only schedules alarms for `type = 'reminder'`). Used to re-arm alarms after a
     * reboot, since AlarmManager alarms don't survive a restart and the app keeps no other record of
     * them. The `type` filter matters: a plain timed to-do has a date+time but never had an alarm, so
     * re-arming it would fabricate a reminder the user never set.
     */
    // archived = 0 (#125): archived items are off ALL active surfaces — including alarm re-arm. Today
    // only undated todos can be archived (so this can't yet match one), but excluding it here keeps the
    // "archived never resurfaces" invariant structural, not accidental, if the archive scope ever widens.
    @Query("SELECT * FROM notes WHERE completed = 0 AND archived = 0 AND type = 'reminder' AND dueDate IS NOT NULL AND dueTime IS NOT NULL")
    suspend fun getReminderNotes(): List<Note>

    /** Open "waiting on <someone>" items — used to auto-resolve one when that counterparty gets in touch. */
    @Query("SELECT * FROM notes WHERE completed = 0 AND archived = 0 AND type = 'waiting_on' AND counterparty IS NOT NULL")
    suspend fun getActiveWaitingOn(): List<Note>

    /** Dated waiting-on follow-up nudges — re-armed after a reboot alongside the reminder alarms. */
    @Query("SELECT * FROM notes WHERE completed = 0 AND archived = 0 AND type = 'waiting_on' AND dueDate IS NOT NULL AND dueTime IS NOT NULL")
    suspend fun getWaitingOnReminders(): List<Note>

    /**
     * Open items tied to a person (a commitment/task with a counterparty), excluding waiting-on items
     * (those auto-resolve on contact instead). Used to surface "you have something with X" the moment
     * X gets in touch.
     */
    @Query("SELECT * FROM notes WHERE completed = 0 AND archived = 0 AND counterparty IS NOT NULL AND type != 'waiting_on'")
    suspend fun getActivePersonNotes(): List<Note>

    /** Retention: drop notes created before [cutoff] (epoch millis). */
    @Query("DELETE FROM notes WHERE createdDate < :cutoff")
    suspend fun deleteNotesOlderThan(cutoff: Long)

    /** Cleanup: drop suggestions that are no longer pending (already approved/rejected). */
    @Query("DELETE FROM suggestions WHERE status != 'pending'")
    suspend fun deletePurgeableSuggestions()

    // ---- Learning memory (rejected senders/keywords) ----
    @Query("SELECT * FROM rejected_patterns WHERE kind = :kind AND value = :value")
    suspend fun rejectedPatternFor(kind: String, value: String): RejectedPattern?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRejectedPattern(pattern: RejectedPattern)

    @Query("SELECT * FROM rejected_patterns")
    suspend fun allRejectedPatterns(): List<RejectedPattern>

    /** Forget one learned pattern (e.g. when an approval walks a sender's penalty back to zero). */
    @Query("DELETE FROM rejected_patterns WHERE kind = :kind AND value = :value")
    suspend fun deleteRejectedPattern(kind: String, value: String)

    /** Forget all learned patterns (e.g. on a full data wipe). */
    @Query("DELETE FROM rejected_patterns")
    suspend fun deleteAllRejectedPatterns()
}
