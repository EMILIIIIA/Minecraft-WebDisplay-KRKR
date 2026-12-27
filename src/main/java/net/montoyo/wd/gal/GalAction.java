package net.montoyo.wd.gal;

import net.montoyo.wd.entity.ScreenData;

/** Closed numeric input vocabulary. No script, selector or arbitrary key name on the wire. */
record GalAction(Kind kind,int x,int y,int arg) {
    enum Kind { CLICK, DOWN, UP, TYPE, WHEEL, PICK, FAST, NEXT }
    static int width(ScreenData d){return d.rotation.isVertical?d.resolution.y:d.resolution.x;}
    static int height(ScreenData d){return d.rotation.isVertical?d.resolution.x:d.resolution.y;}
    static int norm(int n,int size){return Math.clamp(Math.round(n*65535.0/Math.max(1,size)),0,65535);}
    static int pixel(int n,int size){return Math.clamp(Math.round(n*size/65535.0),0,size-1);}
    static GalAction mouse(ScreenData d,int x,int y,int button,boolean wheel){
        return new GalAction(wheel?Kind.WHEEL:Kind.CLICK,norm(x,width(d)),norm(y,height(d)),button);
    }
    static GalAction key(int code,boolean down){return new GalAction(down?Kind.DOWN:Kind.UP,0,0,code);}
    static GalAction physical(Kind kind,int code,int scan,int modifiers,boolean repeat){
        return new GalAction(kind,Math.clamp(scan,0,65535),(modifiers&63)|(repeat?64:0)|128,code);
    }
    boolean keyboard(){return kind==Kind.DOWN||kind==Kind.UP||kind==Kind.TYPE;}
    boolean physical(){return keyboard()&&(y&128)!=0;}
    boolean repeated(){return physical()&&(y&64)!=0;}
    int modifiers(){return y&63;}
    static GalAction pick(int n){return new GalAction(Kind.PICK,0,0,n);}
    boolean release(){return kind==Kind.UP;}
    boolean valid(){
        if(x<0||x>65535||y<0||y>65535)return false;
        return switch(kind){
            case CLICK -> arg>=0&&arg<=2;
            case WHEEL -> arg!=0&&arg>=-10&&arg<=10;
            case TYPE -> arg>=32&&arg<=65535&&x==0&&y<=255;
            case UP,DOWN -> arg>=32&&arg<=348&&y<=255;
            case FAST -> x==0&&y==0&&arg>=0&&arg<=3; // five, auto, cautious, two
            case NEXT -> x==0&&y==0&&(arg==0||arg==1); // native choice / scene
            case PICK -> arg>=0&&arg<16;
        };
    }
    String wire(){return kind+","+x+","+y+","+arg;}
    static GalAction parse(String text){
        String[] fields=text.split(",",-1);
        if(fields.length!=4||text.length()>48)throw new IllegalArgumentException();
        var a=new GalAction(Kind.valueOf(fields[0]),Integer.parseInt(fields[1]),Integer.parseInt(fields[2]),Integer.parseInt(fields[3]));
        if(!a.valid())throw new IllegalArgumentException();
        return a;
    }
}
