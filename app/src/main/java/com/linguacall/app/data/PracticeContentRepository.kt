package com.linguacall.app.data

import com.linguacall.app.model.NewWord
import com.linguacall.app.model.PracticePhrase
import com.linguacall.app.model.Scenario
import com.linguacall.app.model.TargetLanguage
import com.linguacall.app.model.TargetLanguage.ENGLISH
import com.linguacall.app.model.TargetLanguage.FRENCH
import com.linguacall.app.model.TargetLanguage.GERMAN
import com.linguacall.app.model.TargetLanguage.RUSSIAN
import com.linguacall.app.model.TargetLanguage.SPANISH

/**
 * Mock lesson content for every scenario, hand-written for all five
 * target languages so the flow stays coherent no matter which one is
 * selected. This stands in for a real tutoring backend: swap
 * [phrasesFor] for a network-backed source once a provider key is
 * wired up in Settings, the rest of the UI does not need to change.
 */
object PracticeContentRepository {

    fun phrasesFor(scenario: Scenario): List<PracticePhrase> =
        content[scenario].orEmpty()

    private fun phrase(
        en: String,
        es: String,
        fr: String,
        de: String,
        ru: String,
        newWord: NewWord? = null
    ) = PracticePhrase(
        byLanguage = mapOf(
            ENGLISH to en,
            SPANISH to es,
            FRENCH to fr,
            GERMAN to de,
            RUSSIAN to ru
        ),
        translationRu = ru,
        translationEn = en,
        newWord = newWord
    )

    private fun newWord(en: String, es: String, fr: String, de: String, ru: String) = NewWord(
        byLanguage = mapOf(
            ENGLISH to en,
            SPANISH to es,
            FRENCH to fr,
            GERMAN to de,
            RUSSIAN to ru
        ),
        translationRu = ru,
        translationEn = en
    )

    private val content: Map<Scenario, List<PracticePhrase>> = mapOf(
        Scenario.SMALL_TALK to listOf(
            phrase(
                en = "Hello! How are you today?",
                es = "¡Hola! ¿Cómo estás hoy?",
                fr = "Bonjour ! Comment vas-tu aujourd'hui ?",
                de = "Hallo! Wie geht es dir heute?",
                ru = "Привет! Как у тебя дела сегодня?",
                newWord = newWord(en = "today", es = "hoy", fr = "aujourd'hui", de = "heute", ru = "сегодня")
            ),
            phrase(
                en = "What's your name?",
                es = "¿Cómo te llamas?",
                fr = "Comment tu t'appelles ?",
                de = "Wie heißt du?",
                ru = "Как тебя зовут?"
            ),
            phrase(
                en = "Where are you from?",
                es = "¿De dónde eres?",
                fr = "D'où viens-tu ?",
                de = "Woher kommst du?",
                ru = "Откуда ты?"
            ),
            phrase(
                en = "It's nice to meet you!",
                es = "¡Mucho gusto en conocerte!",
                fr = "Ravi de te rencontrer !",
                de = "Schön, dich kennenzulernen!",
                ru = "Приятно познакомиться!"
            )
        ),
        Scenario.RESTAURANT to listOf(
            phrase(
                en = "Could I see the menu, please?",
                es = "¿Podría ver el menú, por favor?",
                fr = "Pourrais-je voir le menu, s'il vous plaît ?",
                de = "Könnte ich die Speisekarte sehen, bitte?",
                ru = "Можно посмотреть меню, пожалуйста?",
                newWord = newWord(en = "menu", es = "menú", fr = "menu", de = "Speisekarte", ru = "меню")
            ),
            phrase(
                en = "I would like a coffee, please.",
                es = "Quisiera un café, por favor.",
                fr = "Je voudrais un café, s'il vous plaît.",
                de = "Ich möchte einen Kaffee, bitte.",
                ru = "Я хотел бы кофе, пожалуйста."
            ),
            phrase(
                en = "Could we have the bill, please?",
                es = "¿Nos podría traer la cuenta, por favor?",
                fr = "Pourrions-nous avoir l'addition, s'il vous plaît ?",
                de = "Könnten wir die Rechnung haben, bitte?",
                ru = "Можно счёт, пожалуйста?",
                newWord = newWord(en = "bill", es = "cuenta", fr = "addition", de = "Rechnung", ru = "счёт")
            ),
            phrase(
                en = "This is delicious, thank you!",
                es = "¡Esto está delicioso, gracias!",
                fr = "C'est délicieux, merci !",
                de = "Das ist köstlich, danke!",
                ru = "Это очень вкусно, спасибо!"
            )
        ),
        Scenario.AIRPORT to listOf(
            phrase(
                en = "Where is the check-in desk?",
                es = "¿Dónde está el mostrador de facturación?",
                fr = "Où est le comptoir d'enregistrement ?",
                de = "Wo ist der Check-in-Schalter?",
                ru = "Где стойка регистрации?",
                newWord = newWord(en = "check-in", es = "facturación", fr = "enregistrement", de = "Check-in", ru = "регистрация")
            ),
            phrase(
                en = "Where is gate number five?",
                es = "¿Dónde está la puerta número cinco?",
                fr = "Où est la porte numéro cinq ?",
                de = "Wo ist Gate Nummer fünf?",
                ru = "Где выход номер пять?"
            ),
            phrase(
                en = "Is the flight on time?",
                es = "¿El vuelo está a tiempo?",
                fr = "Le vol est-il à l'heure ?",
                de = "Ist der Flug pünktlich?",
                ru = "Рейс прибывает по расписанию?"
            ),
            phrase(
                en = "Where is my luggage?",
                es = "¿Dónde está mi equipaje?",
                fr = "Où sont mes bagages ?",
                de = "Wo ist mein Gepäck?",
                ru = "Где мой багаж?",
                newWord = newWord(en = "luggage", es = "equipaje", fr = "bagages", de = "Gepäck", ru = "багаж")
            )
        ),
        Scenario.SHOPPING to listOf(
            phrase(
                en = "How much does this cost?",
                es = "¿Cuánto cuesta esto?",
                fr = "Combien ça coûte ?",
                de = "Wie viel kostet das?",
                ru = "Сколько это стоит?"
            ),
            phrase(
                en = "Do you have this in a different size?",
                es = "¿Tiene esto en otra talla?",
                fr = "Avez-vous ceci dans une autre taille ?",
                de = "Haben Sie das in einer anderen Größe?",
                ru = "У вас есть это в другом размере?",
                newWord = newWord(en = "size", es = "talla", fr = "taille", de = "Größe", ru = "размер")
            ),
            phrase(
                en = "Can I pay by card?",
                es = "¿Puedo pagar con tarjeta?",
                fr = "Puis-je payer par carte ?",
                de = "Kann ich mit Karte bezahlen?",
                ru = "Можно оплатить картой?"
            ),
            phrase(
                en = "Where is the fitting room?",
                es = "¿Dónde está el probador?",
                fr = "Où est la cabine d'essayage ?",
                de = "Wo ist die Umkleidekabine?",
                ru = "Где примерочная?"
            )
        ),
        Scenario.DIRECTIONS to listOf(
            phrase(
                en = "Excuse me, where is the train station?",
                es = "Disculpe, ¿dónde está la estación de tren?",
                fr = "Excusez-moi, où est la gare ?",
                de = "Entschuldigung, wo ist der Bahnhof?",
                ru = "Извините, где находится вокзал?",
                newWord = newWord(en = "station", es = "estación", fr = "gare", de = "Bahnhof", ru = "вокзал")
            ),
            phrase(
                en = "Is it far from here?",
                es = "¿Está lejos de aquí?",
                fr = "C'est loin d'ici ?",
                de = "Ist es weit von hier?",
                ru = "Это далеко отсюда?"
            ),
            phrase(
                en = "Can you show me on the map?",
                es = "¿Puede mostrarme en el mapa?",
                fr = "Pouvez-vous me montrer sur la carte ?",
                de = "Können Sie es mir auf der Karte zeigen?",
                ru = "Можете показать на карте?"
            ),
            phrase(
                en = "Turn left at the next corner.",
                es = "Gira a la izquierda en la próxima esquina.",
                fr = "Tournez à gauche au prochain coin de rue.",
                de = "Biegen Sie an der nächsten Ecke links ab.",
                ru = "Поверните налево на следующем углу."
            )
        )
    )
}
