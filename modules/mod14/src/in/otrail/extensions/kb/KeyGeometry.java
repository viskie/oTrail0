package in.otrail.extensions.kb;

final class KeyGeometry {
  private KeyGeometry(){}
  static float distanceSquared(float x,float y,int left,int top,int right,int bottom){
    float dx=Math.max(0,Math.max(left-x,x-right));
    float dy=Math.max(0,Math.max(top-y,y-bottom));
    return dx*dx+dy*dy;
  }
}
