"""Draws the app icon once and writes it as Android vectors and as logo/icon.svg:
a clapperboard whose two sticks are the blades of a pair of scissors."""
import math, os
INK='#0E0A1F'; WHITE='#FFFFFF'; YEL='#FFD84D'; LIME='#C6FF4A'
def f(x): return ('%.2f'%x).rstrip('0').rstrip('.')
def poly(ps): return 'M'+'L'.join(f'{f(x)},{f(y)}' for x,y in ps)+'z'
def circle(p,r): return f'M{f(p[0]-r)},{f(p[1])}a{f(r)},{f(r)} 0,1 1,{f(2*r)} 0a{f(r)},{f(r)} 0,1 1,{f(-2*r)} 0z'
PIVOT=(39,49); LEN=50; H=5; OPEN=-27
def half(angle,s):
    """Blade to the right, handle to the left of the pivot. s = side of the handle and of the sharp edge."""
    a=math.radians(angle)
    m=lambda x,y:(PIVOT[0]+x*math.cos(a)-y*math.sin(a),PIVOT[1]+x*math.sin(a)+y*math.cos(a))
    # pointed like a blade, the sharp edge is the one that meets the other blade
    blade=poly([m(0,-H),m(LEN-(11 if s<0 else 0),-H),m(LEN-(0 if s<0 else 11),H),m(0,H)])+circle(PIVOT,H)
    stripes=''
    for i in range(3):
        x=6.5+i*12; stripes+=poly([m(x+3.4,-H),m(x+9.4,-H),m(x+5.6,H),m(x-.4,H)] if s<0 else [m(x-.4,-H),m(x+5.6,-H),m(x+9.4,H),m(x+3.4,H)])
    c=m(-20,s*6.5)
    # the arm ends inside the ring's metal, not in its hole
    d=(PIVOT[0]-c[0],PIVOT[1]-c[1]); n=math.hypot(*d); d=(d[0]/n,d[1]/n); e=(c[0]+d[0]*7.5,c[1]+d[1]*7.5)
    arm=poly([(PIVOT[0]+d[1]*3.6,PIVOT[1]-d[0]*3.6),(PIVOT[0]-d[1]*3.6,PIVOT[1]+d[0]*3.6),(e[0]-d[1]*3,e[1]+d[0]*3),(e[0]+d[1]*3,e[1]-d[0]*3)])
    return blade,stripes,arm,circle(c,9.8)+circle(c,5.4)
low,up=half(0,-1),half(OPEN,1)
def board(x0,y0,x1,y1,r): return f'M{x0},{y0}H{x1}V{y1-r}a{r},{r} 0,0 1,-{r} {r}H{x0+r}a{r},{r} 0,0 1,-{r} -{r}z'
slate=board(37,56.5,84,87,5); play='M56,64.5L68.5,71.7L56,79z'
E='evenOdd'; N='nonZero'
shapes=[(INK,slate,N),(LIME,play,N),(YEL,up[2],N),(YEL,low[2],N),(YEL,up[3],E),(YEL,low[3],E),(WHITE,up[0],N),(INK,up[1],N),(WHITE,low[0],N),(INK,low[1],N),(INK,circle(PIVOT,2),N)]
def svg(name,sh): 
    bg='<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop stop-color="#FF4FA3"/><stop offset=".5" stop-color="#8B5CF6"/><stop offset="1" stop-color="#2EE6F5"/></linearGradient></defs>'
    g=''.join(f'<g transform="translate({54-mx*k:.2f} {54-my*k:.2f}) scale({k})">'+''.join(f'<path fill="{c}" fill-rule="{t.lower()}" d="{d}"/>' for c,d,t in part)+'</g>' for part,k,mx,my in sh)
    open(name,'w').write(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108" width="864" height="864">{bg}<rect width="108" height="108" fill="url(#g)"/>{g}</svg>')
S=.76; MX,MY=50.5,56    # keeps the drawing inside the round mask
if __name__=='__main__':
    os.chdir(os.path.dirname(os.path.abspath(__file__))); D='../app/src/main/res/drawable/'
    svg('icon.svg',[(shapes,S,MX,MY)])
    def vec(sh): return f'''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <!-- made by logo/logo.py -->
    <group android:scaleX="{S}" android:scaleY="{S}" android:translateX="{54-MX*S:.2f}" android:translateY="{54-MY*S:.2f}">
'''+''.join(f'        <path android:fillColor="{c}" android:fillType="{t}" android:pathData="{d}" />\n' for c,d,t in sh)+'    </group>\n</vector>\n'
    open(D+'ic_launcher_foreground.xml','w').write(vec(shapes))
    # one colour: what is dark on light becomes a hole
    open(D+'ic_launcher_mono.xml','w').write(vec([(WHITE,slate+play,E),(WHITE,up[2],N),(WHITE,low[2],N),(WHITE,up[3],E),(WHITE,low[3],E),(WHITE,up[0]+up[1],E),(WHITE,low[0]+low[1],E)]))
