package local.quiettv.launcher;

final class SlidePolicy {
    static boolean landscape(int width,int height){
        return width>=480&&height>=240&&width*10L>=height*13L&&width<=height*3L;
    }
    static int interval(int seconds){
        switch(seconds){case 15:return 30;case 30:return 60;case 60:return 120;default:return 15;}
    }
    private SlidePolicy(){}
}
