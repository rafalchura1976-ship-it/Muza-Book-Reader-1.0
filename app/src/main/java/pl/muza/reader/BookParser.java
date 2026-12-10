package pl.muza.reader;

import android.content.Context;
import android.net.Uri;
import android.text.Html;
import android.util.Xml;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import java.io.*;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;
import javax.xml.parsers.*;
import org.w3c.dom.*;
import org.xmlpull.v1.XmlPullParser;

final class BookParser {
    interface Progress { void report(String stage, long done, long total); }
    static final long SOURCE_LIMIT = 1024L * 1024 * 1024;
    static final int HTML_LIMIT = 8 * 1024 * 1024;
    static void check() throws InterruptedIOException { if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Anulowano import"); }
    static final class Sink implements Closeable {
        private final DataOutputStream out;
        private long count; private boolean hasText;
        Sink(File f) throws IOException { out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(f), 65536)); }
        void write(CharSequence s) throws IOException {
            check(); if (count + s.length() > 100_000_000L) throw new IOException("Limit 100 milionów znaków");
            for (int i=0;i<s.length();i++) { if ((i & 4095)==0) check(); char c=s.charAt(i); out.writeChar(c); if (!Character.isWhitespace(c) && c!='\ufeff') hasText=true; }
            count += s.length();
        }
        void part(String s) throws IOException { s=normalize(s); if (!s.isEmpty()) { if(count>0) write("\n\n"); write(s); } }
        public void close() throws IOException { out.close(); }
    }
    static String normalize(String s) { return s.replace("\r", "").replaceAll("(?m)^[ \\t]*\\d+[ \\t]*$", "").replaceAll("(\\p{L})-\\n(\\p{Ll})","$1$2").replaceAll("[ \\t]+"," ").replaceAll("\\n{3,}","\n\n").trim(); }
    static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream(); byte[] b=new byte[16384]; int n;
        while((n=in.read(b))!=-1) { check(); if(out.size()+n>HTML_LIMIT) throw new IOException("Rozdział HTML/XML przekracza 8 MB"); out.write(b,0,n); }
        byte[] a=out.toByteArray(); if(a.length>=2&&((a[0]==-1&&a[1]==-2)||(a[0]==-2&&a[1]==-1)))return new String(a,StandardCharsets.UTF_16);
        String s=new String(a,StandardCharsets.UTF_8); if(s.contains("\ufffd"))s=new String(a,Charset.forName("windows-1250")); return s.replace("\ufeff","");
    }
    static String html(String s) { return Html.fromHtml(s.replaceAll("(?is)<(script|style|head)\\b[^>]*>.*?</\\1>",""),Html.FROM_HTML_MODE_LEGACY).toString(); }
    static Document xml(String s)throws Exception {
        DocumentBuilderFactory f=DocumentBuilderFactory.newInstance(); f.setNamespaceAware(true);
        if(s.contains("<!DOCTYPE")||s.contains("<!ENTITY"))throw new IOException("Niedozwolona deklaracja DTD");
        f.setExpandEntityReferences(false); DocumentBuilder b=f.newDocumentBuilder(); b.setEntityResolver((p,q)->{throw new org.xml.sax.SAXException("Zewnętrzne encje niedozwolone");});
        return b.parse(new org.xml.sax.InputSource(new StringReader(s)));
    }
    static void parse(Context c, Uri uri, String name, File output, Progress progress, long expected)throws Exception {
        File source=File.createTempFile("muza-source-", ".tmp",c.getCacheDir());
        try {
            try(InputStream in=c.getContentResolver().openInputStream(uri); OutputStream out=new BufferedOutputStream(new FileOutputStream(source),65536)) {
                if(in==null)throw new IOException("Nie można otworzyć pliku"); byte[] b=new byte[65536]; long done=0; int n;
                while((n=in.read(b))!=-1){check(); done+=n;if(done>SOURCE_LIMIT)throw new IOException("Plik przekracza 1 GB");out.write(b,0,n);progress.report("Kopiowanie pliku",done,expected);}
            }
            String ext=name.toLowerCase(Locale.ROOT); progress.report("Przygotowanie dokumentu",0,0);
            try(Sink sink=new Sink(output)) {
                if(ext.endsWith(".pdf")) pdf(c,source,sink,progress);
                else if(ext.endsWith(".epub")) epub(source,sink,progress);
                else if(ext.endsWith(".azw3")||ext.endsWith(".prc")||ext.endsWith(".mobi")||ext.endsWith(".azw")) KindleParser.parse(source,c.getCacheDir(),sink,progress);
                else if(ext.endsWith(".docx")) {try(ZipFile z=new ZipFile(source)){ZipEntry e=z.getEntry("word/document.xml");if(e==null)throw new IOException("Brak dokumentu DOCX");try(InputStream in=z.getInputStream(e)){paragraphs(in,sink,true,progress);}}}
                else if(ext.endsWith(".fb2")){try(InputStream in=new FileInputStream(source)){paragraphs(in,sink,false,progress);}}
                else if(ext.endsWith(".txt")) txt(source,sink,progress);
                else if(ext.endsWith(".html")||ext.endsWith(".htm")){try(InputStream in=new FileInputStream(source)){sink.part(html(read(in)));}}
                else throw new IOException("Nieobsługiwany format. Wybierz PDF, EPUB, TXT, DOCX, HTML, FB2, AZW3, PRC, MOBI lub AZW.");
                check(); if(!sink.hasText)throw new IOException("Brak tekstu. Skan PDF wymaga OCR.");
            }
        } finally {source.delete();}
    }
    static void pdf(Context c,File source,Sink sink,Progress progress)throws Exception {
        PDFBoxResourceLoader.init(c);
        MemoryUsageSetting memory=MemoryUsageSetting.setupTempFileOnly(); memory.setTempDir(c.getCacheDir());
        try(PDDocument doc=PDDocument.load(source,memory)) {
            int total=doc.getNumberOfPages();
            // Single traversal, not one full traversal per page. Only the current page is accumulated.
            final StringBuilder page=new StringBuilder();
            Writer writer=new Writer(){public void write(char[] a,int off,int len)throws IOException{check();if(page.length()+len>2_000_000)throw new IOException("Za dużo tekstu na jednej stronie PDF");page.append(a,off,len);}public void flush(){} public void close(){}};
            PDFTextStripper stripper=new PDFTextStripper(){int done=0;
                @Override protected void startPage(PDPage p)throws IOException{check();progress.report("PDF – strona "+(done+1)+" / "+total,done,total);super.startPage(p);}
                @Override protected void endPage(PDPage p)throws IOException{super.endPage(p);sink.part(page.toString());page.setLength(0);done++;progress.report("PDF – odczytano stron: "+done+" / "+total,done,total);}
            };
            stripper.setSortByPosition(true); stripper.setLineSeparator(" "); stripper.setParagraphEnd("\n"); stripper.writeText(doc,writer); if(page.length()>0)sink.part(page.toString());
        }
    }
    static String entry(ZipFile z,String path)throws IOException {ZipEntry e=z.getEntry(path);if(e==null)throw new IOException("Brak elementu: "+path);try(InputStream in=z.getInputStream(e)){return read(in);}}
    static boolean htmlPath(String p){return p.toLowerCase(Locale.ROOT).matches(".+\\.(html|htm|xhtml)");}
    static void epub(File source,Sink sink,Progress progress)throws Exception {
        try(ZipFile z=new ZipFile(source)) {
            String opf=null; if(z.getEntry("META-INF/container.xml")!=null){NodeList roots=xml(entry(z,"META-INF/container.xml")).getElementsByTagNameNS("*","rootfile");if(roots.getLength()>0)opf=((Element)roots.item(0)).getAttribute("full-path");}
            List<String> all=new ArrayList<>();Enumeration<? extends ZipEntry> entries=z.entries();while(entries.hasMoreElements()){check();String p=entries.nextElement().getName();if(opf==null&&p.endsWith(".opf"))opf=p;if(htmlPath(p))all.add(p);}
            List<String> order=new ArrayList<>();if(opf!=null&&z.getEntry(opf)!=null){Document d=xml(entry(z,opf));Map<String,String> ids=new HashMap<>();NodeList items=d.getElementsByTagNameNS("*","item");String base=opf.contains("/")?opf.substring(0,opf.lastIndexOf('/')+1):"";
                for(int j=0;j<items.getLength();j++){Element e=(Element)items.item(j);try{String path=java.net.URI.create(base+e.getAttribute("href").replace(" ","%20")).normalize().getPath();if(path!=null&&z.getEntry(path)!=null)ids.put(e.getAttribute("id"),path);}catch(IllegalArgumentException ignored){}}
                NodeList spine=d.getElementsByTagNameNS("*","itemref");for(int j=0;j<spine.getLength();j++){String path=ids.get(((Element)spine.item(j)).getAttribute("idref"));if(path!=null&&htmlPath(path))order.add(path);}}
            if(order.isEmpty())order=all; int i=0;for(String p:order){check();progress.report("EPUB – rozdział "+(i+1)+" / "+order.size(),i,order.size());sink.part(html(entry(z,p)));i++;}
        }
    }
    static void paragraphs(InputStream in,Sink sink,boolean docx,Progress progress)throws Exception {
        XmlPullParser p=Xml.newPullParser();p.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false);p.setInput(in,null);int depth=-1, count=0, textDepth=-1;
        for(int event=p.getEventType();event!=XmlPullParser.END_DOCUMENT;event=p.nextToken()) {check();if(event==XmlPullParser.DOCDECL)throw new IOException("Niedozwolona deklaracja DTD");
            if(event==XmlPullParser.START_TAG){String tag=p.getName();if(depth<0&&"p".equals(tag)){depth=p.getDepth();if(count>0)sink.write("\n\n");}else if(depth>=0&&docx&&"t".equals(tag))textDepth=p.getDepth();else if(depth>=0&&docx&&("tab".equals(tag)||"br".equals(tag)))sink.write(" ");}
            else if(depth>=0&&(event==XmlPullParser.TEXT||event==XmlPullParser.CDSECT||event==XmlPullParser.ENTITY_REF)){String text=p.getText();if(text!=null){if(!docx||textDepth>=0)sink.write(text);}}
            else if(event==XmlPullParser.END_TAG&&p.getDepth()==textDepth){textDepth=-1;}else if(event==XmlPullParser.END_TAG&&p.getDepth()==depth){depth=-1;count++;if(count%100==0)progress.report("Odczytano akapity: "+count,count,0);}
        }
    }
    static void txt(File f,Sink sink,Progress progress)throws Exception {
        Charset cs=StandardCharsets.UTF_8;try(InputStream in=new FileInputStream(f)){int a=in.read(),b=in.read();if((a==255&&b==254)||(a==254&&b==255))cs=StandardCharsets.UTF_16;}
        if(cs==StandardCharsets.UTF_8){try(Reader r=new InputStreamReader(new FileInputStream(f),cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT))){char[] b=new char[32768];while(r.read(b)!=-1)check();}catch(CharacterCodingException e){cs=Charset.forName("windows-1250");}}
        try(Reader r=new BufferedReader(new InputStreamReader(new FileInputStream(f),cs),32768)){char[] b=new char[32768];int n;long done=0;while((n=r.read(b))!=-1){check();sink.write(new String(b,0,n).replace("\r","").replace("\ufeff",""));done+=n;progress.report("TXT – znaków: "+done,done,0);}}
    }
}
