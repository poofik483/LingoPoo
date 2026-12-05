package com.linguacall.app.ui.practice

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.linguacall.app.R
import com.linguacall.app.model.PracticeMessage
import com.linguacall.app.model.TargetLanguage

private const val TYPE_TUTOR = 0
private const val TYPE_USER = 1
private const val TYPE_CORRECTION = 2
private const val TYPE_SYSTEM = 3

class PracticeAdapter(
    private val targetLanguageProvider: () -> TargetLanguage,
    private val explanationIsRussianProvider: () -> Boolean
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val items = mutableListOf<PracticeMessage>()

    fun submit(newItems: List<PracticeMessage>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun addMessage(message: PracticeMessage) {
        items.add(message)
        notifyItemInserted(items.size - 1)
    }

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is PracticeMessage.Tutor -> TYPE_TUTOR
        is PracticeMessage.UserReply -> TYPE_USER
        is PracticeMessage.Correction -> TYPE_CORRECTION
        is PracticeMessage.SystemNote -> TYPE_SYSTEM
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_TUTOR -> TutorViewHolder(inflater.inflate(R.layout.item_message_tutor, parent, false))
            TYPE_USER -> UserViewHolder(inflater.inflate(R.layout.item_message_user, parent, false))
            TYPE_CORRECTION -> CorrectionViewHolder(inflater.inflate(R.layout.item_message_correction, parent, false))
            else -> SystemViewHolder(inflater.inflate(R.layout.item_message_system, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = items[position]
        when (holder) {
            is TutorViewHolder -> holder.bind(
                item as PracticeMessage.Tutor,
                targetLanguageProvider(),
                explanationIsRussianProvider()
            )
            is UserViewHolder -> holder.bind(item as PracticeMessage.UserReply)
            is CorrectionViewHolder -> holder.bind(item as PracticeMessage.Correction)
            is SystemViewHolder -> holder.bind(item as PracticeMessage.SystemNote)
        }
    }

    private class TutorViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val phraseText: TextView = view.findViewById(R.id.tutorPhraseText)
        private val playButton: ImageView = view.findViewById(R.id.tutorPlayButton)
        private val reveal: TextView = view.findViewById(R.id.tutorTranslationReveal)
        private val translation: TextView = view.findViewById(R.id.tutorTranslationText)
        private val newWordChip: LinearLayout = view.findViewById(R.id.tutorNewWordChip)
        private val newWordText: TextView = view.findViewById(R.id.tutorNewWordText)

        fun bind(item: PracticeMessage.Tutor, targetLanguage: TargetLanguage, explanationIsRussian: Boolean) {
            phraseText.text = item.phrase.text(targetLanguage)
            translation.text = item.phrase.translation(explanationIsRussian)
            translation.visibility = View.GONE
            reveal.visibility = View.VISIBLE

            reveal.setOnClickListener {
                translation.visibility = View.VISIBLE
                reveal.visibility = View.GONE
            }

            playButton.setOnClickListener {
                it.animate().scaleX(1.25f).scaleY(1.25f).setDuration(120).withEndAction {
                    it.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }.start()
            }

            val newWord = item.phrase.newWord
            if (newWord != null) {
                newWordChip.visibility = View.VISIBLE
                newWordText.text = "${newWord.word(targetLanguage)} — ${newWord.translation(explanationIsRussian)}"
            } else {
                newWordChip.visibility = View.GONE
            }
        }
    }

    private class UserViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val text: TextView = view.findViewById(R.id.userReplyText)
        fun bind(item: PracticeMessage.UserReply) {
            text.text = item.text
        }
    }

    private class CorrectionViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val text: TextView = view.findViewById(R.id.correctionText)
        fun bind(item: PracticeMessage.Correction) {
            text.text = item.suggestion
        }
    }

    private class SystemViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val text: TextView = view.findViewById(R.id.systemNoteText)
        fun bind(item: PracticeMessage.SystemNote) {
            text.text = item.text
        }
    }
}
