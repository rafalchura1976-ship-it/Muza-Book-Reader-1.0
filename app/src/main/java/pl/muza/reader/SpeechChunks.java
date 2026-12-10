package pl.muza.reader;

import java.util.Locale;

/** Keeps book positions separate from speech text; groups punctuation and whitespace. */
final class SpeechChunks {
    enum Gap { NONE, COMMA, DOT, PARAGRAPH }
    static final class Part {
        final String text; final int end; final Gap gap;
        Part(String text,int end,Gap gap){this.text=text;this.end=end;this.gap=gap;}
    }
    static Part next(BookText book,int start) {
        int n=book.length(), i=start;
        // Bounded scan, including blank passages.
        int limit=Math.min(n,start+600);
        while(i<limit && Character.isWhitespace(book.charAt(i))) i++;
        if(i==limit) return new Part("",i,Gap.NONE);
        int begin=i, end=i; Gap gap=Gap.NONE;
        for(;i<limit;i++) {
            char c=book.charAt(i);
            if(c=='.'||c==',') {
                if(i>0&&i+1<n&&Character.isDigit(book.charAt(i-1))&&Character.isDigit(book.charAt(i+1))) continue;
                if(c=='.'&&abbreviation(book,begin,i)) continue;
            }
            if(c==','||c=='.'||c=='!'||c=='?'||c=='…'||c=='\n') {
                gap=c==','?Gap.COMMA:c=='\n'?Gap.PARAGRAPH:Gap.DOT;
                end=i+1;
                while(end<n&&end<limit) {
                    char d=book.charAt(end);
                    if(d=='\n'){gap=Gap.PARAGRAPH;end++;}
                    else if(d=='.'||d=='!'||d=='?'||d=='…'){if(gap!=Gap.PARAGRAPH)gap=Gap.DOT;end++;}
                    else if(d=='"'||d=='”'||d=='»'||d=='’'||d==')'||d==']'||d==' '||d=='\t'||d=='\r')end++;
                    else break;
                }
                break;
            }
        }
        if(end==begin){end=limit;if(end<n){int cut=end;while(cut>begin&&!Character.isWhitespace(book.charAt(cut-1)))cut--;if(cut>begin)end=cut;else if(Character.isHighSurrogate(book.charAt(end-1)))end--;}}
        String text=book.substring(begin,end).trim();
        // Preserve natural intonation and punctuation for TTS; only PCM edge silence is trimmed.
        boolean hasSpeech=false;for(int j=0;j<text.length();j++)if(Character.isLetterOrDigit(text.charAt(j))){hasSpeech=true;break;}
        return new Part(hasSpeech?text:"",end,gap);
    }
    private static boolean abbreviation(BookText b,int start,int dot){
        int a=dot;while(a>start&&dot-a<12&&(Character.isLetter(b.charAt(a-1))||b.charAt(a-1)=='.'))a--;
        String w=b.substring(a,dot).toLowerCase(Locale.ROOT);
        if(w.length()==1&&Character.isLetter(w.charAt(0))&&dot+1<b.length()&&Character.isLetter(b.charAt(dot+1)))return true;
        return w.matches("np|dr|prof|mgr|inż|itd|itp|m\\.in|tj|tzn|ul|nr|godz|str|św|ks|ok|r|ww|zob|por");
    }
}
