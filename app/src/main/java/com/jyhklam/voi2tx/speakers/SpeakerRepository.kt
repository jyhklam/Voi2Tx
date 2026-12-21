package com.jyhklam.voi2tx.speakers

import androidx.room.withTransaction
import com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity
import com.jyhklam.voi2tx.data.db.PersonEntity
import com.jyhklam.voi2tx.data.db.PersonRow
import com.jyhklam.voi2tx.data.db.VoiceProfileEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.stt.LineWord
import com.jyhklam.voi2tx.stt.TranscriptLine
import com.jyhklam.voi2tx.stt.TranscriptLines
import com.jyhklam.voi2tx.stt.TranscriptionService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.util.UUID

/** A meeting's speaker as shown: [name] null means "Speaker [number]". */
data class NamedSpeaker(
    val number: Int,
    val personId: String?,
    val name: String?,
    val isMe: Boolean,
    /** Matched by voice (not named by hand in this meeting). */
    val recognised: Boolean,
    val talkMillis: Long,
)

/** Who a speaker or line really is, as chosen on the meeting screen. */
sealed interface AssignTarget {
    data class Speaker(val number: Int) : AssignTarget
    data class Person(val id: String) : AssignTarget
    data class NewPerson(val name: String) : AssignTarget
    /** The person who recorded; [name] names them if they have no person yet. */
    data class Me(val name: String) : AssignTarget
}

/**
 * Naming and fixing a meeting's speakers, and the People list (v1.2). Naming teaches the person's
 * voice; fixing a wrong match takes this meeting's voice back out of the wrong person. Line moves and
 * splits are new transcript versions, marked by hand so "Find speakers again" keeps them.
 */
class SpeakerRepository(
    private val db: Voi2TxDatabase,
    private val voiceModel: suspend () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.speakerDao()

    fun observe(captureId: String): Flow<List<NamedSpeaker>> =
        combine(dao.observeSpeakers(captureId), dao.people()) { speakers, people ->
            val byId = people.associateBy { it.id }
            speakers.map { s ->
                val p = s.personId?.let(byId::get)
                NamedSpeaker(s.number, p?.id, p?.name, p?.isMe == true, p != null && s.source == VoiceMatch.AUTO, s.talkMillis)
            }
        }

    fun people(): Flow<List<PersonRow>> = dao.peopleRows()

    /**
     * Names speaker [number]: an existing person ([personId]), a new one ([newName]), or neither to
     * make it "Speaker N" again.
     */
    suspend fun name(captureId: String, number: Int, personId: String?, newName: String?, isMe: Boolean = false) = db.withTransaction {
        val now = clock()
        val row = dao.speaker(captureId, number) ?: MeetingSpeakerEntity(captureId, number, null, null, 0, VoiceMatch.MANUAL, null)
        val target = when {
            !newName.isNullOrBlank() -> PersonEntity(UUID.randomUUID().toString(), newName.trim(), isMe, now, now, null).also { dao.upsertPerson(it) }.id
            personId != null -> personId.also { id -> if (isMe) dao.person(id)?.let { dao.upsertPerson(it.copy(isMe = true, updatedAt = now)) } }
            else -> null
        }
        if (isMe && target != null) dao.clearMe(target, now)
        val old = row.personId
        if (old != target) {
            val vector = row.vector?.let(Vectors::unpack)
            val model = voiceModel()
            if (vector != null && model != null) {
                // The old person learnt this voice if it was named by hand or matched for sure.
                if (old != null && (row.source == VoiceMatch.MANUAL || (row.similarity ?: 0f) >= SpeakerTuning.SURE_THRESHOLD)) unlearn(old, model, vector)
                if (target != null) learn(target, model, vector)
            }
        }
        dao.upsertSpeaker(row.copy(personId = target, source = VoiceMatch.MANUAL, similarity = null))
        db.meetingDao().touchMeeting(captureId, now)
    }

    /**
     * Line [lineIndex] (or, when null, every line of speaker [from]) was said by [target]. A line given to
     * a person not yet speaking in this meeting gets a new speaker number for them.
     */
    suspend fun assign(captureId: String, lineIndex: Int?, from: Int?, target: AssignTarget) = db.withTransaction {
        val person: Pair<String?, String?>? = when (target) { // (existing person id, or a new name)
            is AssignTarget.Speaker -> null
            is AssignTarget.Person -> target.id to null
            is AssignTarget.NewPerson -> null to target.name
            is AssignTarget.Me -> dao.me()?.let { it.id to null } ?: (null to target.name)
        }
        val isMe = target is AssignTarget.Me
        when {
            target is AssignTarget.Speaker && lineIndex == null -> merge(captureId, requireNotNull(from), target.number)
            target is AssignTarget.Speaker -> moveLine(captureId, lineIndex!!, target.number)
            lineIndex == null -> name(captureId, requireNotNull(from), person!!.first, person.second, isMe)
            else -> {
                val existing = person!!.first?.let { id -> dao.speakers(captureId).firstOrNull { it.personId == id } }
                if (existing != null) {
                    moveLine(captureId, lineIndex, existing.number)
                } else {
                    val number = (dao.speakers(captureId).maxOfOrNull { it.number } ?: 0) + 1
                    moveLine(captureId, lineIndex, number)
                    name(captureId, number, person.first, person.second, isMe)
                }
            }
        }
    }

    /** Line [index] was said by speaker [toNumber] (a new number adds a speaker). */
    suspend fun moveLine(captureId: String, index: Int, toNumber: Int) = db.withTransaction {
        if (dao.speaker(captureId, toNumber) == null) {
            dao.upsertSpeaker(MeetingSpeakerEntity(captureId, toNumber, null, null, 0, VoiceMatch.MANUAL, null))
        }
        rewrite(captureId) { lines -> lines.map { if (it.index == index) it.copy(speaker = toNumber, manual = true) else it } }
    }

    /** Splits line [index] before character [at], for when two people's words ran together. */
    suspend fun splitLine(captureId: String, index: Int, at: Int) = db.withTransaction {
        rewrite(captureId) { lines ->
            lines.flatMap { line ->
                if (line.index != index || at <= 0 || at >= line.text.length) return@flatMap listOf(line)
                val firstText = line.text.substring(0, at).trim()
                val raw = line.text.substring(at)
                val secondText = raw.trim()
                if (firstText.isEmpty() || secondText.isEmpty()) return@flatMap listOf(line)
                val offset = at + (raw.length - raw.trimStart().length)
                val firstWords = line.words.filter { it.charEnd <= at }
                val secondWords = line.words.filter { it.charEnd > at }
                    .map { LineWord(it.startMillis, it.endMillis, (it.charEnd - offset).coerceIn(1, secondText.length)) }
                val (firstEnd, secondStart) = if (firstWords.isNotEmpty() && secondWords.isNotEmpty()) {
                    firstWords.last().endMillis to secondWords.first().startMillis
                } else {
                    val t = line.startMillis + (line.endMillis - line.startMillis) * at / line.text.length
                    t to t
                }
                listOf(
                    line.copy(endMillis = firstEnd, text = firstText, manual = true, words = firstWords),
                    line.copy(startMillis = secondStart, text = secondText, manual = true, words = secondWords),
                )
            }.mapIndexed { i, l -> l.copy(index = i) }
        }
    }

    /** Speaker [from] was really speaker [into]: their lines join and [from] goes. */
    suspend fun merge(captureId: String, from: Int, into: Int) = db.withTransaction {
        if (from == into) return@withTransaction
        val a = dao.speaker(captureId, from) ?: return@withTransaction
        val b = dao.speaker(captureId, into) ?: return@withTransaction
        rewrite(captureId) { lines -> lines.map { if (it.speaker == from) it.copy(speaker = into) else it } }
        dao.deleteSpeaker(captureId, from)
        dao.upsertSpeaker(b.copy(talkMillis = a.talkMillis + b.talkMillis, personId = b.personId ?: a.personId))
    }

    suspend fun rename(personId: String, name: String) = db.withTransaction {
        val clean = name.trim()
        if (clean.isEmpty()) return@withTransaction
        dao.person(personId)?.let { dao.upsertPerson(it.copy(name = clean, updatedAt = clock())) }
        dao.touchMeetingsOf(personId, clock())
    }

    /** [from] and [into] are the same person: one name, one voice profile per model. */
    suspend fun mergePeople(from: String, into: String) = db.withTransaction {
        if (from == into) return@withTransaction
        val now = clock()
        val a = dao.person(from) ?: return@withTransaction
        val b = dao.person(into) ?: return@withTransaction
        for (pa in dao.profilesOf(from)) {
            val pb = dao.profile(into, pa.modelId)
            val va = Vectors.unpack(pa.vector)
            val merged = if (pb == null) {
                pa.copy(personId = into, updatedAt = now)
            } else {
                val vb = Vectors.unpack(pb.vector)
                val n = pa.meetings + pb.meetings
                val v = if (va.size != vb.size || n <= 0) vb else FloatArray(vb.size) { (va[it] * pa.meetings + vb[it] * pb.meetings) / n }
                pb.copy(vector = Vectors.pack(v), meetings = n, updatedAt = now)
            }
            dao.upsertProfile(merged)
        }
        dao.deleteProfiles(from)
        dao.touchMeetingsOf(from, now)
        dao.repointSpeakers(from, into)
        dao.upsertPerson(a.copy(isMe = false, deletedAt = now, updatedAt = now))
        dao.upsertPerson(b.copy(isMe = b.isMe || a.isMe, updatedAt = now))
    }

    /** Removes a person and their voice; their meetings show "Speaker N" again. */
    suspend fun deletePerson(personId: String) = db.withTransaction {
        val now = clock()
        val p = dao.person(personId) ?: return@withTransaction
        dao.deleteProfiles(personId)
        dao.touchMeetingsOf(personId, now)
        dao.repointSpeakers(personId, null)
        dao.upsertPerson(p.copy(isMe = false, deletedAt = now, updatedAt = now))
    }

    /** Every voice profile and every meeting's voice data; names stay. */
    suspend fun forgetAllVoices() = dao.deleteAllVoiceData()

    private suspend fun learn(personId: String, model: String, vector: FloatArray) {
        val current = dao.profile(personId, model)
        val v = VoiceMatch.learn(current?.vector?.let(Vectors::unpack), current?.meetings ?: 0, vector)
        dao.upsertProfile(VoiceProfileEntity(personId, model, Vectors.pack(v), (current?.meetings ?: 0) + 1, clock()))
    }

    private suspend fun unlearn(personId: String, model: String, vector: FloatArray) {
        val current = dao.profile(personId, model) ?: return
        val v = VoiceMatch.unlearn(Vectors.unpack(current.vector), current.meetings, vector)
        if (v == null) dao.deleteProfile(personId, model)
        else dao.upsertProfile(current.copy(vector = Vectors.pack(v), meetings = current.meetings - 1, updatedAt = clock()))
    }

    /** Writes the latest lines, changed by [change], as a new transcript version. */
    private suspend fun rewrite(captureId: String, change: (List<TranscriptLine>) -> List<TranscriptLine>) {
        val modelDao = db.modelDao()
        val latest = modelDao.latestTranscript(captureId) ?: return
        val lines = TranscriptLines.parse(latest.segmentsJson, latest.text)
        val updated = change(lines)
        if (updated == lines) return
        modelDao.insertTranscript(
            latest.copy(
                id = UUID.randomUUID().toString(), version = latest.version + 1, text = TranscriptLines.join(updated),
                segmentsJson = TranscriptLines.toJson(updated), origin = TranscriptionService.EDIT, createdAt = clock(),
            ),
        )
        db.meetingDao().touchMeeting(captureId, clock())
    }
}
