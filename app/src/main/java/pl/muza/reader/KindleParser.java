package pl.muza.reader;

import java.io.*;
import java.nio.charset.*;
import java.util.*;
import android.text.Html;

/** Text-only PalmDOC/MOBI/KF8 importer. Raw records are spooled to disk. */
final class KindleParser {
    private static final int LIMIT = 8*1024*1024;
    private static final long RAW_LIMIT = 256L*1024*1024;
    private static IOException bad(String s){return new IOException("Kindle/PRC: "+s);}
    private static int u(byte[] b,int p){return b[p]&255;}
    private static int u16(byte[] b,int p){return (u(b,p)<<8)|u(b,p+1);}
    private static long u32(byte[] b,int p){return ((long)u16(b,p)<<16)|u16(b,p+2);}
    private static int num(long n)throws IOException{if(n<0||n>Integer.MAX_VALUE)throw bad("nieprawidłowy indeks");return (int)n;}
    private static boolean sig(byte[] b,int p,String s){if(p<0||p+s.length()>b.length)return false;for(int j=0;j<s.length();j++)if(u(b,p+j)!=s.charAt(j))return false;return true;}
    private static final class Records implements Closeable {
        final RandomAccessFile in; final long[] offsets;
        Records(File f)throws IOException{
            in=new RandomAccessFile(f,"r");try{byte[] h=new byte[78];in.readFully(h);if((u16(h,32)&1)!=0)throw bad("plik PRC jest aplikacją PalmOS, nie książką");
                if(!sig(h,60,"BOOKMOBI")&&!sig(h,60,"TEXtREAd"))throw bad("nieznany typ pliku");
                int n=u16(h,76);if(n<2||78L+8L*n>in.length())throw bad("uszkodzony nagłówek");offsets=new long[n+1];
                for(int i=0;i<n;i++){offsets[i]=in.readInt()&0xffffffffL;in.skipBytes(4);if(offsets[i]<78L+8L*n||offsets[i]>in.length()||(i>0&&offsets[i]<offsets[i-1]))throw bad("uszkodzona tabela rekordów");}offsets[n]=in.length();
            }catch(IOException|RuntimeException e){in.close();throw e;}
        }
        byte[] get(int i)throws IOException{if(i<0||i>=offsets.length-1)throw bad("rekord poza plikiem");long len=offsets[i+1]-offsets[i];if(len>LIMIT)throw bad("rekord większy niż 8 MB");byte[] b=new byte[(int)len];in.seek(offsets[i]);in.readFully(b);return b;}
        public void close()throws IOException{in.close();}
    }
    static byte[] palm(byte[] in,int len)throws IOException{
        byte[] out=new byte[Math.min(LIMIT/8,Math.max(16,len*10+10))];int w=0;
        for(int p=0;p<len;){int c=u(in,p++);if(w+10>out.length)throw bad("za duży rekord tekstowy");
            if(c>=1&&c<=8){if(p+c>len)throw bad("uszkodzona kompresja PalmDOC");System.arraycopy(in,p,out,w,c);w+=c;p+=c;}
            else if(c<128)out[w++]=(byte)c;
            else if(c>=192){out[w++]=32;out[w++]=(byte)(c^128);}
            else {if(p>=len)throw bad("uszkodzona kompresja PalmDOC");int pair=(c<<8)|u(in,p++),d=(pair>>3)&2047,n=(pair&7)+3;if(d==0||d>w)throw bad("uszkodzona kompresja PalmDOC");for(int k=0;k<n;k++){out[w]=out[w-d];w++;}}
        }return Arrays.copyOf(out,w);
    }
    static int textLength(byte[] b,int flags)throws IOException{
        int end=b.length;
        for(int f=flags>>>1;f!=0;f>>>=1)if((f&1)!=0){int size=0,shift=0;boolean stop=false;for(int p=end-1;p>=0&&shift<28;p--,shift+=7){int c=u(b,p);size|=(c&127)<<shift;if((c&128)!=0){stop=true;break;}}if(!stop||size<=0||size>end)throw bad("uszkodzone dane końcowe rekordu");end-=size;}
        if((flags&1)!=0){if(end<1)throw bad("brak końca rekordu");end-=(u(b,end-1)&3)+1;}if(end<0)throw bad("uszkodzony rekord");return end;
    }
    private static final class Huff {
        final int[] lens=new int[256]; final boolean[] terminal=new boolean[256];final long[] upper=new long[256],min=new long[33],max=new long[33];
        final ArrayList<byte[]> dict=new ArrayList<>();final BitSet plain=new BitSet(),active=new BitSet();long stored=0;
        Huff(Records r,byte[] h)throws IOException{
            int start=num(u32(h,0x70)),count=num(u32(h,0x74));if(count<2||count>4096)throw bad("nieprawidłowa tablica HUFF");byte[] t=r.get(start);if(!sig(t,0,"HUFF")||t.length<24)throw bad("brak HUFF");int a=num(u32(t,8)),b=num(u32(t,12));if(a>t.length-1024||b>t.length-256)throw bad("uszkodzona tablica HUFF");
            for(int i=0;i<256;i++){long v=u32(t,a+i*4);int n=(int)v&31;if(n==0)throw bad("nieprawidłowy kod HUFF");lens[i]=n;terminal[i]=(v&128)!=0;upper[i]=(((v>>>8)+1)<<(32-n))-1;}
            for(int i=1;i<=32;i++){min[i]=u32(t,b+(i-1)*8)<<(32-i);max[i]=((u32(t,b+(i-1)*8+4)+1)<<(32-i))-1;}
            for(int k=1;k<count;k++){BookParser.check();byte[] d=r.get(start+k);if(!sig(d,0,"CDIC")||d.length<16)throw bad("brak CDIC");int total=num(u32(d,8)),bits=num(u32(d,12));if(bits>16||total>250000||total<dict.size())throw bad("za duży słownik CDIC");int n=Math.min(1<<bits,total-dict.size());if(16+2*n>d.length)throw bad("uszkodzony CDIC");for(int i=0;i<n;i++){int p=16+u16(d,16+2*i);if(p>d.length-2)throw bad("uszkodzony CDIC");int v=u16(d,p),size=v&32767;if(p+2+size>d.length||(stored+=size)>32L*1024*1024)throw bad("za duży słownik CDIC");if((v&32768)!=0)plain.set(dict.size());dict.add(Arrays.copyOfRange(d,p+2,p+2+size));}}
        }
        byte[] decode(byte[] b,int length,int depth)throws IOException{
            if(depth>32)throw bad("zagnieżdżony słownik HUFF");ByteArrayOutputStream out=new ByteArrayOutputStream();int bit=0,limit=length*8;
            while(bit<limit){if((bit&4095)==0)BookParser.check();long code=0;for(int j=0;j<32;j++){int at=bit+j;code=(code<<1)|(at<limit?((u(b,at>>>3) >>> (7-(at&7)))&1):0);}int idx=(int)(code>>>24),n=lens[idx];long hi=upper[idx];if(!terminal[idx]){while(n<=32&&code<min[n])n++;if(n>32)throw bad("uszkodzony kod HUFF");hi=max[n];}if(bit+n>limit)break;bit+=n;if(code>hi)throw bad("uszkodzony kod HUFF");long entry=(hi-code)>>>(32-n);if(entry<0||entry>=dict.size())throw bad("indeks poza słownikiem HUFF");int p=(int)entry;byte[] phrase=dict.get(p);if(!plain.get(p)){if(active.get(p))throw bad("cykliczny słownik HUFF");active.set(p);try{phrase=decode(phrase,phrase.length,depth+1);}finally{active.clear(p);}if((stored+=phrase.length)>48L*1024*1024)throw bad("za duży rozwinięty słownik");dict.set(p,phrase);plain.set(p);}if(out.size()+phrase.length>LIMIT/8)throw bad("za duży rekord HUFF");out.write(phrase,0,phrase.length);}
            return out.toByteArray();
        }
    }
    private static final class Entry{String name;Map<Integer,int[]> tags=new HashMap<>();int get(int tag,int i)throws IOException{int[] a=tags.get(tag);if(a==null||i>=a.length)throw bad("brak danych indeksu KF8");return a[i];}}
    private static int vwi(byte[] b,int[] p,int end)throws IOException{long v=0;for(int i=0;i<5&&p[0]<end;i++){int x=u(b,p[0]++);v=(v<<7)|(x&127);if((x&128)!=0)return num(v);}throw bad("uszkodzony indeks KF8");}
    private static List<Entry> index(Records r,int id)throws IOException{
        List<Entry> out=new ArrayList<>();if(id==-1)return out;byte[] m=r.get(id);if(!sig(m,0,"INDX")||m.length<28)throw bad("brak INDX");int start=num(u32(m,4)),count=num(u32(m,24));if(!sig(m,start,"TAGX")||start>m.length-12||count>10000)throw bad("brak TAGX");int size=num(u32(m,start+4)),controls=num(u32(m,start+8));if(size<12||size>m.length-start||size%4!=0||controls<1||controls>32)throw bad("uszkodzony TAGX");
        for(int k=1;k<=count;k++){BookParser.check();byte[] d=r.get(id+k);if(!sig(d,0,"INDX")||d.length<28)throw bad("brak rekordu INDX");int at=num(u32(d,20)),n=num(u32(d,24));if(!sig(d,at,"IDXT")||at+4L+2L*n>d.length||out.size()+n>100000)throw bad("uszkodzony IDXT");
            for(int i=0;i<n;i++){int p=u16(d,at+4+i*2),end=i+1<n?u16(d,at+6+i*2):at;if(p>=end||end>at)throw bad("uszkodzony wpis INDX");int len=u(d,p++);if(p+len+controls>end)throw bad("uszkodzony wpis INDX");Entry e=new Entry();e.name=new String(d,p,len,StandardCharsets.US_ASCII);p+=len;int cb=0;int[] cursor={p+controls};List<int[]> pending=new ArrayList<>();
                for(int q=start+12;q<start+size;q+=4){int tag=u(m,q),per=u(m,q+1),mask=u(m,q+2);if(u(m,q+3)==1){cb++;continue;}if(cb>=controls)throw bad("uszkodzony TAGX");int v=u(d,p+cb)&mask;if(v==0)continue;if(v==mask&&Integer.bitCount(mask)>1)pending.add(new int[]{tag,-1,vwi(d,cursor,end)});else pending.add(new int[]{tag,(v>>>Integer.numberOfTrailingZeros(mask))*per,0});}
                for(int[] x:pending){ArrayList<Integer> values=new ArrayList<>();if(x[1]<0){if(x[2]>end-cursor[0])throw bad("uszkodzony TAGX");int stop=cursor[0]+x[2];while(cursor[0]<stop)values.add(vwi(d,cursor,stop));}else{if(x[1]>end-cursor[0])throw bad("uszkodzony TAGX");for(int j=0;j<x[1];j++)values.add(vwi(d,cursor,end));}int[] arr=new int[values.size()];for(int j=0;j<arr.length;j++)arr[j]=values.get(j);e.tags.put(x[0],arr);}out.add(e);
            }
        }return out;
    }
    private static byte[] slice(RandomAccessFile r,long off,int n,long end)throws IOException{if(off<0||n<0||n>LIMIT||off+n>end)throw bad("za duży lub uszkodzony rozdział KF8");byte[] b=new byte[n];r.seek(off);r.readFully(b);return b;}
    private static int idx(byte[] h,int at)throws IOException{long n=u32(h,at);return n==0xffffffffL?-1:num(n);}
    static void parse(File f,File cache,BookParser.Sink sink,BookParser.Progress progress)throws Exception{
        File raw=File.createTempFile("muza-kindle-",".raw",cache);
        try(Records r=new Records(f)){
            byte[] h=r.get(0);if(h.length<16)throw bad("brak nagłówka PalmDOC");boolean mobi=sig(h,16,"MOBI");int comp=u16(h,0),count=u16(h,8);long declared=u32(h,4);if(u16(h,12)!=0)throw bad("książka chroniona DRM – nieobsługiwana");if(count<1||count>=r.offsets.length-1||declared>RAW_LIMIT)throw bad("nieprawidłowy rozmiar tekstu");
            int ver=mobi?num(u32(h,36)):0,encoding=mobi?num(u32(h,28)):1252;Charset cs=encoding==65001?StandardCharsets.UTF_8:Charset.forName("windows-1252");if(encoding!=65001&&encoding!=1252)throw bad("nieobsługiwane kodowanie: "+encoding);
            int flags=mobi&&h.length>=244&&u32(h,20)>=228?u16(h,242):0;Huff hf=comp==17480?new Huff(r,h):null;if(comp!=1&&comp!=2&&hf==null)throw bad("nieobsługiwana kompresja: "+comp);
            long written=0;try(OutputStream out=new BufferedOutputStream(new FileOutputStream(raw))){for(int i=1;i<=count;i++){BookParser.check();byte[] b=r.get(i);int len=textLength(b,flags);byte[] decoded=comp==1?Arrays.copyOf(b,len):comp==2?palm(b,len):hf.decode(b,len,0);if(written+decoded.length>RAW_LIMIT)throw bad("tekst przekracza limit 256 MB");int n=(int)Math.min(decoded.length,Math.max(0,declared-written));out.write(decoded,0,n);written+=n;progress.report("Kindle – rekord "+i+" / "+count,i,count);}}
            if(written!=declared)throw bad("niepełny tekst książki");
            if(!mobi){try(Reader in=new BufferedReader(new InputStreamReader(new FileInputStream(raw),cs))){char[] b=new char[16384];int n;while((n=in.read(b))!=-1){BookParser.check();sink.write(new String(b,0,n).replace("\r",""));}}return;}
            if(ver>=8){if(h.length<256)throw bad("brak indeksów KF8");int sk=idx(h,252),fr=idx(h,248);long mainEnd=written;if(u32(h,196)>1){int fd=idx(h,192);byte[] fdst=r.get(fd);if(!sig(fdst,0,"FDST")||fdst.length<20||u32(fdst,12)!=0)throw bad("uszkodzony FDST");mainEnd=u32(fdst,16);if(mainEnd>written)throw bad("uszkodzony FDST");}
                List<Entry> skeletons=index(r,sk),fragments=index(r,fr);if(!skeletons.isEmpty()){try(RandomAccessFile rr=new RandomAccessFile(raw,"r")){int fpos=0,part=0;for(Entry e:skeletons){BookParser.check();int start=e.get(6,0),size=e.get(6,1),n=e.get(1,0);byte[] chapter=slice(rr,start,size,mainEnd);long next=(long)start+size;for(int i=0;i<n;i++){if(fpos>=fragments.size())throw bad("brak fragmentu KF8");Entry fe=fragments.get(fpos++);int at;try{at=Integer.parseInt(fe.name)-start;}catch(NumberFormatException ex){throw bad("nieznana pozycja fragmentu");}int len=fe.get(6,1);if(at<0||at>chapter.length||len>LIMIT-chapter.length)throw bad("uszkodzony lub za duży rozdział KF8");byte[] frag=slice(rr,next,len,mainEnd);next+=len;byte[] joined=new byte[chapter.length+len];System.arraycopy(chapter,0,joined,0,at);System.arraycopy(frag,0,joined,at,len);System.arraycopy(chapter,at,joined,at+len,chapter.length-at);chapter=joined;}sink.part(BookParser.html(new String(chapter,cs)));progress.report("AZW3 – rozdział "+(++part)+" / "+skeletons.size(),part,skeletons.size());}if(fpos!=fragments.size())throw bad("niekompletny indeks fragmentów");}return;}if(!fragments.isEmpty())throw bad("brak indeksu rozdziałów KF8");try(RandomAccessFile rr=new RandomAccessFile(raw,"rw")){rr.setLength(mainEnd);}}
            // Legacy MOBI HTML is one stream. Filter markup without loading the complete book.
            try(Reader in=new BufferedReader(new InputStreamReader(new FileInputStream(raw),cs),32768)){streamHtml(in,sink);}
        }catch(IndexOutOfBoundsException|IllegalArgumentException ex){throw bad("uszkodzony lub nieobsługiwany wariant pliku");}finally{raw.delete();}
    }
    private static void streamHtml(Reader in,BookParser.Sink sink)throws IOException{
        StringBuilder text=new StringBuilder();String hidden="";int c;
        int scanned=0;while((c=in.read())!=-1){if((++scanned&4095)==0)BookParser.check();if(c=='<'){StringBuilder tag=new StringBuilder();int q,quote=0;while((q=in.read())!=-1){if(q=='>'&&quote==0)break;if(q=='\''||q=='"'){if(quote==0)quote=q;else if(quote==q)quote=0;}if(tag.length()<4096)tag.append((char)q);}String name=tag.toString().trim().toLowerCase(Locale.ROOT).split("[\\s/]",2)[0];boolean close=tag.toString().trim().startsWith("/");if(close){String z=tag.toString().trim().substring(1).toLowerCase(Locale.ROOT);name=z.split("[\\s/]",2)[0];}if(hidden.equals(name)&&close)hidden="";else if(hidden.isEmpty()&&!close&&(name.equals("head")||name.equals("style")||name.equals("script")))hidden=name;else if(hidden.isEmpty()&&(name.equals("br")||name.equals("p")||name.equals("div")||name.equals("li")||name.equals("mbp:pagebreak")||name.matches("h[1-6]")))text.append('\n');}
            else if(hidden.isEmpty()&&c!=0)text.append((char)c);
            if(text.length()>=16384){BookParser.check();int cut=text.length();int amp=text.lastIndexOf("&");if(amp>=cut-32&&text.indexOf(";",amp)<0)cut=amp;if(cut>0){sink.write(decodeEntities(text.substring(0,cut)));text.delete(0,cut);}}
        }if(text.length()>0)sink.write(decodeEntities(text.toString()));
    }
    private static String decodeEntities(String s){java.util.regex.Matcher m=java.util.regex.Pattern.compile("&(?:#[xX]?[0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]+);").matcher(s);StringBuffer out=new StringBuffer();while(m.find())m.appendReplacement(out,java.util.regex.Matcher.quoteReplacement(Html.fromHtml(m.group(),Html.FROM_HTML_MODE_LEGACY).toString()));m.appendTail(out);return out.toString();}
}
