package com.voxentra.core.language

import com.voxentra.core.model.ContactMatch
import com.voxentra.core.model.DraftField
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.Reply
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft

/**
 * Spoken/displayed assistant replies in English and Kiswahili. Only masked identifiers are used.
 * Kiswahili phrasing should be reviewed by a native speaker before release (see docs/TEST_REPORT.md).
 */
object Phrases {
    fun typeName(t: PaymentType) = when (t) {
        PaymentType.SEND_MONEY -> "Send Money" to "Tuma Pesa"
        PaymentType.BUY_GOODS -> "Buy Goods" to "Lipa kwa Till"
        PaymentType.PAYBILL -> "Pay Bill" to "Lipa Bili"
        PaymentType.AIRTIME -> "Buy Airtime" to "Nunua Airtime"
    }

    private fun amountEn(d: TransactionDraft) = d.amount?.display() ?: "—"

    private fun targetEn(d: TransactionDraft): String = when (d.type) {
        PaymentType.SEND_MONEY, PaymentType.AIRTIME -> when (val r = d.recipient) {
            is ResolvedRecipient.Phone -> listOfNotNull(r.label, "number ending ${r.phone.lastThree}").joinToString(", ")
            ResolvedRecipient.OwnNumber -> "your own number"
            null -> "—"
        }
        PaymentType.BUY_GOODS -> "till number ${d.till.orEmpty().spaced()}"
        PaymentType.PAYBILL -> "paybill ${d.businessNumber.orEmpty().spaced()}, account ${d.accountRef.orEmpty().spaced()}"
    }

    private fun targetSw(d: TransactionDraft): String = when (d.type) {
        PaymentType.SEND_MONEY, PaymentType.AIRTIME -> when (val r = d.recipient) {
            is ResolvedRecipient.Phone -> listOfNotNull(r.label, "namba inayoishia ${r.phone.lastThree}").joinToString(", ")
            ResolvedRecipient.OwnNumber -> "namba yako mwenyewe"
            null -> "—"
        }
        PaymentType.BUY_GOODS -> "till namba ${d.till.orEmpty().spaced()}"
        PaymentType.PAYBILL -> "paybill ${d.businessNumber.orEmpty().spaced()}, akaunti ${d.accountRef.orEmpty().spaced()}"
    }

    /** Digits read one by one so TTS does not say "one hundred twenty three thousand…". */
    private fun String.spaced() = toCharArray().joinToString(" ")

    fun readBack(d: TransactionDraft): Reply {
        val (en, sw) = typeName(d.type)
        return Reply(
            "$en: ${amountEn(d)} to ${targetEn(d)}. Please check the details on screen. When you are ready, tap Continue yourself — voice alone never sends money.",
            "$sw: ${amountEn(d)} kwa ${targetSw(d)}. Tafadhali kagua maelezo kwenye skrini. Ukiwa tayari, bonyeza Endelea wewe mwenyewe — sauti pekee haitumi pesa.",
        )
    }

    fun updated(d: TransactionDraft): Reply {
        val r = readBack(d)
        return Reply("Updated. ${r.en}", "Nimebadilisha. ${r.sw}")
    }

    fun ask(field: DraftField, type: PaymentType): Reply = when (field) {
        DraftField.RECIPIENT -> if (type == PaymentType.AIRTIME) {
            Reply("Which number is the airtime for? Say \"my number\" or the phone number.", "Airtime ni ya namba gani? Sema \"namba yangu\" au namba ya simu.")
        } else {
            Reply("Who should I send it to? Say a contact name or the full phone number.", "Nitumie nani? Sema jina la mtu au namba kamili ya simu.")
        }
        DraftField.AMOUNT -> Reply("How much, in shillings?", "Kiasi gani, kwa shilingi?")
        DraftField.TILL -> Reply("What is the till number?", "Till namba ni ipi?")
        DraftField.BUSINESS_NUMBER -> Reply("What is the paybill business number?", "Namba ya biashara ya paybill ni ipi?")
        DraftField.ACCOUNT -> Reply("What is the account number?", "Namba ya akaunti ni ipi?")
    }

    fun choose(name: String, matches: List<ContactMatch>): Reply {
        val en = matches.mapIndexed { i, m -> "${i + 1}, ${m.displayName}, ending ${m.phone.lastThree}" }.joinToString("; ")
        val sw = matches.mapIndexed { i, m -> "${i + 1}, ${m.displayName}, inayoishia ${m.phone.lastThree}" }.joinToString("; ")
        return Reply(
            "I found ${matches.size} contacts matching $name: $en. Which one? You can say \"the first one\".",
            "Nimepata watu ${matches.size} wanaoitwa $name: $sw. Ni yupi? Unaweza kusema \"wa kwanza\".",
        )
    }

    fun contactNotFound(name: String) = Reply(
        "I couldn't find $name in your contacts. Please say the full phone number.",
        "Sikumpata $name kwenye anwani zako. Tafadhali sema namba kamili ya simu.",
    )

    val contactsOff = Reply(
        "Contact lookup is off, so I can't look up names. Please say the full phone number, or turn on contacts in Settings.",
        "Utafutaji wa anwani umezimwa. Tafadhali sema namba kamili ya simu, au washa anwani kwenye Mipangilio.",
    )

    val ambiguousAmount = Reply("I heard more than one amount. Exactly how much?", "Nimesikia kiasi zaidi ya kimoja. Ni kiasi gani hasa?")
    val invalidPhone = Reply(
        "That doesn't look like a complete Kenyan mobile number. Please say all ten digits, starting with zero.",
        "Hiyo haionekani kuwa namba kamili ya simu ya Kenya. Tafadhali sema tarakimu zote kumi, kuanzia sifuri.",
    )
    val amountRange = Reply("That amount isn't valid. Please say an amount in shillings.", "Kiasi hicho si sahihi. Tafadhali sema kiasi kwa shilingi.")
    val invalidTill = Reply("That till number doesn't look right. Please say it again.", "Till namba hiyo haionekani sahihi. Tafadhali sema tena.")
    val invalidBusiness = Reply("That paybill number doesn't look right. Please say it again.", "Namba ya paybill haionekani sahihi. Tafadhali sema tena.")
    val paymentTypeUnclear = Reply(
        "Is that a till number (Buy Goods) or a paybill? Say \"till\" or \"paybill\" with the number.",
        "Ni till (Lipa kwa Till) au paybill? Sema \"till\" au \"paybill\" pamoja na namba.",
    )
    val secret = Reply(
        "Please never say your PIN or any code aloud. I ignored that. You only ever enter your PIN inside M-PESA.",
        "Tafadhali usiseme PIN yako wala nambari ya siri kwa sauti. Nimepuuza hilo. PIN huwekwa ndani ya M-PESA pekee.",
    )
    val cancelled = Reply("Okay, I've stopped. Nothing was sent by Voxentra.", "Sawa, nimesimama. Voxentra haijatuma chochote.")
    val nothingToCorrect = Reply("There's nothing to change yet. What would you like to do?", "Hakuna cha kubadilisha bado. Ungependa kufanya nini?")
    val whatToChange = Reply("Okay. What would you like to change?", "Sawa. Ungependa kubadilisha nini?")
    val notUnderstood = Reply(
        "Sorry, I didn't catch that. You can say, for example, \"send 500 shillings to Brian\".",
        "Samahani, sijaelewa. Unaweza kusema, kwa mfano, \"tuma mia tano kwa Brian\".",
    )
    val selfNotForSend = Reply("I can't send money to your own number. Who is it for?", "Siwezi kutuma pesa kwa namba yako mwenyewe. Ni ya nani?")
    val openingProvider = Reply("Opening M-PESA.", "Ninafungua M-PESA.")
    val openingSimulator = Reply("Opening the simulator. No real money is used.", "Ninafungua kiigaji. Hakuna pesa halisi inayotumika.")
    val balance = Reply(
        "I can't see your balance, and I never guess it. I'll open M-PESA: choose your account balance option and enter your PIN in M-PESA itself.",
        "Siwezi kuona salio lako, na sibahatishi. Nitafungua M-PESA: chagua salio la akaunti, kisha weka PIN ndani ya M-PESA yenyewe.",
    )
    val history = Reply(
        "Your official statement is only in M-PESA. I'll open it; look for the statement option. Voxentra's own history is not an M-PESA ledger.",
        "Taarifa rasmi iko ndani ya M-PESA pekee. Nitaifungua; tafuta sehemu ya taarifa. Historia ya Voxentra si taarifa ya M-PESA.",
    )
    val help = Reply(
        "You can say: send 500 shillings to Brian; lipa mia mbili kwa till 123456; pay bill 888880 account 123; buy airtime for my number; or cancel. I prepare the details, you review and confirm in M-PESA.",
        "Unaweza kusema: tuma mia tano kwa Brian; lipa mia mbili kwa till 123456; lipa bili 888880 akaunti 123; nunua airtime kwa namba yangu; au acha. Mimi naandaa maelezo, wewe unakagua na kuthibitisha ndani ya M-PESA.",
    )
    val reviewOnScreen = Reply(
        "The details are on screen. Please review them and tap the button yourself — I can't confirm payments by voice.",
        "Maelezo yako kwenye skrini. Tafadhali yakague na ubonyeze kitufe wewe mwenyewe — siwezi kuthibitisha malipo kwa sauti.",
    )
    val whatNext = Reply("What would you like to do with that?", "Ungependa kufanya nini na hiyo?")
    val newTransaction = Reply("Okay, starting a new request instead.", "Sawa, naanza ombi jipya badala yake.")
}
