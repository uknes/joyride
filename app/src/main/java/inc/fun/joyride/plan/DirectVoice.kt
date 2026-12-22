package inc.`fun`.joyride.plan

/** Conservative fast path: no network round trip for an unambiguous single spoken command. */
internal object DirectVoice {
    private val multiple = Regex("""\b(and|then|after that|et puis|ensuite|puis)\b""",RegexOption.IGNORE_CASE)
    fun normalize(words:String):String = words.trim().replace(Regex("""^(?:(?:hey|hi|okay|ok)\s+)?capri[,:!]?\s+""",RegexOption.IGNORE_CASE),"").replace(Regex("""^(?:(?:please|can you|could you|would you)\s+)+""",RegexOption.IGNORE_CASE),"").trim()
    fun controlRequest(words:String):Boolean = Regex(
        """^(?:(?:please|can you|could you|would you)\s+)*(open|launch|start|go|back|home|scroll|swipe|tap|click|press|select|choose|type|show|search|find|navigate|google|maps|set a timer|set timer|dial|call|send a text|text|read the screen|look at|ouvre|ouvrir|lance|retour|défile|clique|cherche|va)\b""",
        RegexOption.IGNORE_CASE).containsMatchIn(normalize(words))
    fun visualRequest(words:String):Boolean = Regex("""\b((read|describe|look at|see|what is on|what's on) (the |my |this )?(screen|écran)|what do you see|what can you see|lis l'écran)\b""",RegexOption.IGNORE_CASE).containsMatchIn(words)
    fun query(words:String):String?=Regex("""\b(?:search(?:\s+for)?|look\s+for|find)\s+(.{1,180})$""",RegexOption.IGNORE_CASE).find(words.trim())?.groupValues?.get(1)?.trim()?.trimEnd('.','!','?')
    fun stopRequest(words:String):Boolean = words.trim().lowercase().trimEnd('!','.','?') in setOf("stop","stop capri","pause","pause capri","stop listening","arrête","arrête capri")
    fun endRequest(words:String):Boolean = words.trim().lowercase().trimEnd('!','.','?') in setOf("end session","end capri session","quit capri","goodbye capri","ferme capri")
    data class Step(val words:String,val command:Phone.Command)
    fun sequence(words:String):List<Step>? {
        val clauses=normalize(words).split(Regex("""\s+(?:and then|and|then|et puis|ensuite|puis)\s+(?=(?:please\s+)?(?:open|launch|tap|click|press|type|scroll|swipe|go|back|home|google|navigate|set|dial|ouvre|lance|clique)\b)""",RegexOption.IGNORE_CASE))
        if(clauses.size !in 1..4) return null
        return clauses.map { Step(it,parse(it)?:return null) }
    }
    fun parse(words:String):Phone.Command? {
        val text=normalize(words).trimEnd('.','!','?')
        if(multiple.containsMatchIn(text)) return null
        val low=text.lowercase()
        return when(low) {
            "home","go home","go to home screen","go to the home screen","accueil","écran d'accueil" -> Phone.Command("home","")
            "back","go back","retour","reviens" -> Phone.Command("back","")
            "scroll down","swipe up","défile vers le bas" -> Phone.Command("scroll","down")
            "scroll up","swipe down","défile vers le haut" -> Phone.Command("scroll","up")
            "open settings","open the settings","ouvre les paramètres" -> Phone.Command("settings","general")
            "open wifi settings","open wi-fi settings","ouvre les paramètres wifi" -> Phone.Command("settings","wifi")
            "open bluetooth settings" -> Phone.Command("settings","bluetooth")
            "open display settings" -> Phone.Command("settings","display")
            else -> {
                val rules=listOf(
                    Regex("^(?:open|launch|ouvre|lance) (.{1,100})$",RegexOption.IGNORE_CASE) to "open",
                    Regex("^(?:tap|click|press|clique sur) (.{1,100})$",RegexOption.IGNORE_CASE) to "tap",
                    Regex("^(?:type|write) (.{1,180})$",RegexOption.IGNORE_CASE) to "type",
                    Regex("^(?:search the web for|google|cherche sur internet) (.{1,180})$",RegexOption.IGNORE_CASE) to "search",
                    Regex("^(?:navigate to|show on maps|maps) (.{1,180})$",RegexOption.IGNORE_CASE) to "maps",
                    Regex("^(?:dial) ([+0-9 -]{3,24})$",RegexOption.IGNORE_CASE) to "dial"
                )
                val pair=rules.firstNotNullOfOrNull { (regex,action) -> regex.matchEntire(text)?.let { action to it.groupValues[1].trim() } }
                if(pair!=null) {
                    if(pair.first in setOf("tap","open") && Regex("""^(?:it|this|that|the one|the app|the icon)(?:\s.*)?$""",RegexOption.IGNORE_CASE).matches(pair.second))return null
                    return Phone.validated(pair.first,if(pair.first=="tap")pair.second.replace(Regex("""\s+button$""",RegexOption.IGNORE_CASE),"") else pair.second)
                }
                val timer=Regex("^set (?:a )?timer (?:for )?(\\d{1,5}) (seconds?|minutes?|hours?)$",RegexOption.IGNORE_CASE).matchEntire(text)
                if(timer!=null) {
                    val n=timer.groupValues[1].toLong()*when(timer.groupValues[2].lowercase().first()) {'m'->60;'h'->3600;else->1}
                    return Phone.validated("timer",n.toString())
                }
                null
            }
        }
    }
}

internal object DirectSafety {
    // Never dispatch security, authorization, financial, messaging-submit or destructive actions.
    private val sensitive = Regex("""\b(pay|payment|purchase|buy|checkout|order|send|submit|transfer|withdraw|deposit|confirm|allow|grant|authorize|accept|agree|install|uninstall|delete|remove|reset|erase|cancel subscription|sign in|log in|password|passcode|pin|otp|verify|verification|subscribe|share|publish|post|call|dial|block|report|permission|approve|save|payer|acheter|envoyer|supprimer|autoriser|confirmer|valider|installer|abonner|partager)\b""", RegexOption.IGNORE_CASE)
    private val sensitivePackage = Regex("""(bank|wallet|finance|payment|password|authenticator|permissioncontroller|packageinstaller|securitycenter|systemui|com\.android\.settings|com\.google\.android\.gms)""",RegexOption.IGNORE_CASE)
    private val navigation=Regex("""^(search|explore|home|back|next|previous|library|menu|more|more options|browse|discover|play|pause|resume|videos|music|albums|artists|songs|results|tabs|open|rechercher|accueil|suivant|précédent|bibliothèque|lecture|pause)$""",RegexOption.IGNORE_CASE)
    private val riskyScreen=Regex("""\b(checkout|payment method|card number|security code|one.time password|verification code|enter password|grant permission|confirm purchase|confirm deletion|wire transfer|bank transfer|authorize payment|delete account|mot de passe|code de vérification|paiement)\b""",RegexOption.IGNORE_CASE)
    fun blockedScreenLabel(label:String)=riskyScreen.containsMatchIn(label)
    fun safePackage(pkg:String)=pkg.isNotBlank() && !sensitivePackage.containsMatchIn(pkg)
    fun safeLabel(label:String)=label.length in 1..100 && !sensitive.containsMatchIn(label) && !label.any{it.isISOControl()} &&
        !Regex("""[\w.+-]+@[\w.-]+|\d{5,}""").containsMatchIn(label)
    fun mayExecute(cmd:Phone.Command,words:String):Boolean {
        if(!DirectVoice.controlRequest(words) && DirectVoice.parse(words)==null) return false
        return when(cmd.action) {
            "timer"->Regex("""\b(timer|minuteur)\b""",RegexOption.IGNORE_CASE).containsMatchIn(words)
            "dial"->Regex("""\b(dial|call|appelle)\b""",RegexOption.IGNORE_CASE).containsMatchIn(words)
            "sms"->Regex("""\b(sms|text|message)\b""",RegexOption.IGNORE_CASE).containsMatchIn(words)
            "settings"->Regex("""\b(settings|paramètres|wifi|bluetooth)\b""",RegexOption.IGNORE_CASE).containsMatchIn(words)
            "search"->Regex("""\b(search|google|find|cherche)\b""",RegexOption.IGNORE_CASE).containsMatchIn(words)
            "maps"->Regex("""\b(maps|navigate|directions|itinéraire)\b""",RegexOption.IGNORE_CASE).containsMatchIn(words)
            "tap"->mayTap(cmd.value,words)
            "type"->DirectVoice.parse(words)?.let{it.action=="type" && it.value==cmd.value}==true || DirectVoice.query(words)?.equals(cmd.value,true)==true
            else->true
        }
    }
    fun mayTap(label:String,words:String):Boolean {
        if(!safeLabel(label)) return false
        if(navigation.matches(label.trim())) return true
        val explicit=DirectVoice.parse(words)
        if(explicit?.action=="tap" && explicit.value.equals(label,true))return true
        if(!DirectVoice.controlRequest(words))return false
        val cleaned=words.lowercase()
        if(Regex("""\b(?:tap|click|press|select|choose|open)\s+(?:it|this|that|the one)\b""").containsMatchIn(cleaned))return true
        // Grounded ordinary navigation to a label the user actually mentioned.
        val name=label.trim().lowercase()
        return name.length>=4 && cleaned.contains(name)
    }
}
