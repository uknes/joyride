package inc.`fun`.joyride.plan

/** Speak complete phrases as text arrives. Never read a JSON control envelope aloud. */
internal class SpeechChunks {
    private val pending=StringBuilder()
    private var checked=false
    private var blocked=false
    fun add(delta:String,final:Boolean=false):List<String> {
        if(blocked)return emptyList()
        pending.append(delta)
        if(!checked) {
            val first=pending.firstOrNull{!it.isWhitespace()}
            if(first==null)return emptyList()
            checked=true
            if(first=='{' || first=='[' || first=='`') { blocked=true;pending.setLength(0);return emptyList() }
        }
        val result=mutableListOf<String>()
        while(pending.isNotEmpty()) {
            var cut=-1
            for(i in 0 until pending.length) {
                if(pending[i] in charArrayOf('.','!','?','\n') && i>=10 &&
                    (i+1<pending.length && pending[i+1].isWhitespace() || final && i+1==pending.length)) { cut=i+1;break }
            }
            if(cut<0 && pending.length>=96)cut=pending.lastIndexOf(" ",88).takeIf{it>=24}?.plus(1)?:0
            if(cut<=0 && final)cut=pending.length
            if(cut<=0)break
            val part=pending.substring(0,cut).trim()
            pending.delete(0,cut)
            if(part.isNotBlank())result.add(part)
        }
        return result
    }
}
