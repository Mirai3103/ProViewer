import math
def rpoly(pts, radii):
    """Polygon with per-vertex corner radius (convex or concave), as SVG path with arcs."""
    n=len(pts); d=[]
    for i in range(n):
        p0=pts[i-1]; p1=pts[i]; p2=pts[(i+1)%n]; r=radii[i]
        v1=(p0[0]-p1[0],p0[1]-p1[1]); v2=(p2[0]-p1[0],p2[1]-p1[1])
        l1=math.hypot(*v1); l2=math.hypot(*v2)
        u1=(v1[0]/l1,v1[1]/l1); u2=(v2[0]/l2,v2[1]/l2)
        ang=math.acos(max(-1,min(1,u1[0]*u2[0]+u1[1]*u2[1])))
        t=r/math.tan(ang/2) if r else 0
        a=(p1[0]+u1[0]*t,p1[1]+u1[1]*t); b=(p1[0]+u2[0]*t,p1[1]+u2[1]*t)
        cross=v1[0]*v2[1]-v1[1]*v2[0]
        sweep=0 if cross>0 else 1
        d.append(("M" if i==0 else "L")+f"{a[0]:.2f} {a[1]:.2f}")
        if r: d.append(f"A{r} {r} 0 0 {sweep} {b[0]:.2f} {b[1]:.2f}")
    return " ".join(d)+"Z"
def rect(x0,y0,x1,y1,tl,tr,br,bl):
    return rpoly([(x0,y0),(x1,y0),(x1,y1),(x0,y1)],[tl,tr,br,bl])
def svg(paths,w=256,h=256):
    body="\n".join(f'  <path fill="#000" fill-rule="evenodd" d="{p}"/>' for p in paths)
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}">\n{body}\n</svg>\n'
def save(name,paths,**k): open(name,"w").write(svg(paths,**k))

# A — Panel P: page split into panels; bottom-right panel removed -> P
R=36
stem=rect(24,24,88,232,R,8,8,R)
bowl=rect(104,24,232,152,8,R,60,8)+" "+rect(136,56,196,120,6,6,24,6)
save("a-v2.svg",[stem,bowl])

# B — Dynamic gutter: manga page, 15deg diagonal gutter + one horizontal gutter
t=math.tan(math.radians(15)); g=8/math.cos(math.radians(15))
xt,xb=156,156-208*t
left=rpoly([(24,24),(xt-g,24),(xb-g,232),(24,232)],[R,8,8,R])
yh=118  # horizontal gutter centre on right side
def xon(y): return xt-(y-24)*t
rt=rpoly([(xt+g,24),(232,24),(232,yh-8),(xon(yh-8)+g,yh-8)],[8,R,8,8])
rb=rpoly([(xon(yh+8)+g,yh+8),(232,yh+8),(232,232),(xb+g,232)],[8,8,R,8])
save("b-v2.svg",[left,rt,rb])

# C — Balloon P: speech balloon bowl + tail as stem, counter hole
cx,cy,r=128,100,76
k=0.5523
def circ(cx,cy,r,rev=False):
    s=-1 if rev else 1
    return (f"M{cx-r} {cy} A{r} {r} 0 1 {1 if not rev else 0} {cx+r} {cy} "
            f"A{r} {r} 0 1 {1 if not rev else 0} {cx-r} {cy}Z")
# tail: from circle leftmost point straight down, tip, back up to circle
x0=cx-r
tipy=232
# point on circle lower-left at angle 120deg (svg y down)
a=math.radians(112); px,py=cx+r*math.cos(a),cy+r*math.sin(a)
outer=(f"M{x0} {cy} A{r} {r} 0 1 1 {px:.2f} {py:.2f} L{x0+10} {tipy-4} "
       f"Q{x0} {tipy+2} {x0} {tipy-12} Z")
save("c-v2.svg",[outer+" "+circ(cx,cy,30)])
