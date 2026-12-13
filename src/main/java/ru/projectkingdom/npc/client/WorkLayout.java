package ru.projectkingdom.npc.client;

/** GUI-scaled pixels, shared by drawing, hit testing and keyboard navigation. */
record WorkLayout(int x,int y,int width,int height,int left,int top,int rows) {
    static final int ROW=21, BUTTON=19;
    static WorkLayout of(int width,int height,boolean tabs){
        int w=Math.min(520,width-12), h=Math.min(338,height-12);
        int x=(width-w)/2,y=(height-h)/2;
        int offset=tabs?52:30;
        return new WorkLayout(x,y,w,h,Math.max(124,w*42/100),y+offset,Math.max(1,(h-offset-28)/ROW));
    }
    int divider(){return x+left;}
    int right(){return x+width;}
    int bottom(){return y+height;}
    int actionTop(){return bottom()-28;}
    int detailWidth(){return width-left-22;}
    int detailX(){return divider()+11;}
    int detailTop(){return top+28;}
    int lines(){return Math.max(1,(actionTop()-detailTop()-10)/11);}
    int tabX(int i){return x+6+(width-12)*i/5;}
    int rowAt(double mx,double my){
        if(mx<x+5||mx>=divider()-3||my<top||my>=top+rows*ROW)return -1;
        return (int)(my-top)/ROW;
    }
    int scroll(int first,int delta,int size){
        return Math.max(0,Math.min(first+delta,size-rows));
    }
}
