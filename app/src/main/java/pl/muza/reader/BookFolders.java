package pl.muza.reader;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

/** SAF only: never rename a directory unless the selected book is its verified child. */
final class BookFolders {
    private static final String LOCAL="com.android.externalstorage.documents";
    static final class Result {
        final Uri uri; final String name,message; final boolean needPermission,renamed;
        Result(Uri u,String n,String m,boolean need,boolean renamed){uri=u;name=n;message=m;needPermission=need;this.renamed=renamed;}
    }
    private static Result none(){return new Result(null,null,null,false,false);}
    private static Result permission(){return new Result(null,null,null,true,false);}
    private static Result error(String m){return new Result(null,null,m,false,false);}
    static String unmark(String s){return s.startsWith("-- ")?s.substring(3):s;}
    static String stem(String s){s=unmark(s);int p=s.lastIndexOf('.');return p>0?s.substring(0,p):s;}
    static boolean matches(String folder,String file){return unmark(folder).equalsIgnoreCase(stem(file));}
    private static String parent(String id){int p=id.lastIndexOf('/');if(p>=0)return id.substring(0,p);int colon=id.indexOf(':');return colon>=0&&colon<id.length()-1?id.substring(0,colon+1):null;}
    private static String leaf(String id){return id.substring(Math.max(id.lastIndexOf('/'),id.indexOf(':'))+1);}
    static boolean localMatch(Uri uri,String title){try{if(!LOCAL.equals(uri.getAuthority()))return false;String p=parent(DocumentsContract.getDocumentId(uri));return p!=null&&!leaf(p).isEmpty()&&matches(leaf(p),title);}catch(Exception e){return false;}}
    static Uri parentPickerHint(Uri uri){try{if(!LOCAL.equals(uri.getAuthority()))return null;String p=parent(DocumentsContract.getDocumentId(uri));if(p==null)return null;String grand=parent(p);return grand==null?null:DocumentsContract.buildDocumentUri(LOCAL,grand);}catch(Exception e){return null;}}
    private static Uri doc(Uri tree,String id){return DocumentsContract.buildDocumentUriUsingTree(tree,id);}
    private static final String[] COL={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_FLAGS};
    private static final class Entry{String id,name,mime;long flags;Entry(Cursor c){id=c.getString(0);name=c.getString(1);mime=c.getString(2);flags=c.getLong(3);}}
    private static Entry get(ContentResolver r,Uri u){try(Cursor c=r.query(u,COL,null,null,null)){return c!=null&&c.moveToFirst()?new Entry(c):null;}}
    private static Entry child(ContentResolver r,Uri tree,String folder,String id,String name,boolean directory){
        Uri u=DocumentsContract.buildChildDocumentsUriUsingTree(tree,folder);Entry result=null;
        try(Cursor c=r.query(u,COL,null,null,null)){if(c==null)return null;while(c.moveToNext()){Entry e=new Entry(c);if(directory!=Document.MIME_TYPE_DIR.equals(e.mime))continue;if(id!=null?!id.equals(e.id):!name.equals(e.name))continue;if(result!=null)return null;result=e;}}return result;
    }
    private static Entry findFolder(ContentResolver r,Uri tree,String root,String fileId,String name){
        if(LOCAL.equals(tree.getAuthority())){
            String p=parent(fileId);if(p==null||p.equals(root)||!matches(leaf(p),name))return null;
            if(!(root.endsWith(":")?p.startsWith(root):p.startsWith(root+"/")))return null;
            Entry e=get(r,doc(tree,p));return e!=null&&Document.MIME_TYPE_DIR.equals(e.mime)&&matches(e.name,name)&&child(r,tree,p,fileId,null,false)!=null?e:null;
        }
        // Other providers: only examine matching immediate subfolders of the explicitly selected parent.
        Uri u=DocumentsContract.buildChildDocumentsUriUsingTree(tree,root);
        try(Cursor c=r.query(u,COL,null,null,null)){if(c==null)return null;while(c.moveToNext()){Entry e=new Entry(c);if(Document.MIME_TYPE_DIR.equals(e.mime)&&matches(e.name,name)&&child(r,tree,e.id,fileId,null,false)!=null)return e;}}return null;
    }
    static Result rename(Context context,String treeText,String fileKey,String title,boolean read){
        Uri file=Uri.parse(fileKey);boolean local=localMatch(file,title);
        if(treeText.isEmpty())return local?permission():none();
        boolean changed=false;
        try{
            Uri tree=Uri.parse(treeText);if(!tree.getAuthority().equals(file.getAuthority()))return local?permission():none();
            String root=DocumentsContract.getTreeDocumentId(tree),fileId=DocumentsContract.getDocumentId(file);
            ContentResolver r=context.getContentResolver();Entry folder=findFolder(r,tree,root,fileId,title);
            if(folder==null)return local?permission():none();
            String desired=read?"-- "+unmark(folder.name):unmark(folder.name);
            if(desired.equals(folder.name))return none();
            if((folder.flags&Document.FLAG_SUPPORTS_RENAME)==0)return error("Dostawca nie pozwala zmienić nazwy katalogu.");
            Entry book=child(r,tree,folder.id,fileId,null,false);if(book==null)return error("Nie potwierdzono położenia książki; katalog pozostawiono bez zmian.");
            String parentId=LOCAL.equals(tree.getAuthority())?parent(folder.id):root;
            if(parentId!=null&&child(r,tree,parentId,null,desired,true)!=null)return error("Katalog o tej nazwie już istnieje; nie zmieniono nazwy.");
            Uri newFolder=DocumentsContract.renameDocument(r,doc(tree,folder.id),desired);
            if(newFolder==null)return error("Nie udało się zmienić nazwy katalogu.");changed=true;
            String newId=DocumentsContract.getDocumentId(newFolder);
            Entry newBook=child(r,tree,newId,null,book.name,false);
            if(newBook==null&&LOCAL.equals(tree.getAuthority())){String expected=newId+"/"+book.name;Entry candidate=get(r,doc(tree,expected));if(candidate!=null&&book.name.equals(candidate.name)&&!Document.MIME_TYPE_DIR.equals(candidate.mime))newBook=candidate;}
            if(newBook==null)return new Result(null,null,null,false,true);
            return new Result(doc(tree,newBook.id),newBook.name,null,false,true);
        }catch(SecurityException e){return changed?new Result(null,null,null,false,true):local?permission():error("Brak dostępu do katalogu.");}
        catch(Exception e){return changed?new Result(null,null,null,false,true):error("Nie udało się oznaczyć katalogu.");}
    }
}
