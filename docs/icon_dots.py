import math, random
INK="#1C1B1A"; PAPER="#F6F3EE"; RED="#D62828"; YEL="#F2B705"
random.seed(11)
def inpoly(x,y,poly):
    c=False; n=len(poly)
    for i in range(n):
        x1,y1=poly[i]; x2,y2=poly[(i+1)%n]
        if (y1>y)!=(y2>y) and x<(x2-x1)*(y-y1)/(y2-y1)+x1: c=not c
    return c
# scene geometry in "visible" units: the launcher shows 0..72 of a canvas that runs -18..90
SUN=(39,14.5)
red=[(-18,48),(-4,38),(4,43),(17,21),(27,35),(34,31),(44,41),(60,26),(70,38),(78,33),(90,40),(90,90),(-18,90)]
faces=[[(17,21),(27,35),(29,56),(18,56)],[(60,26),(70,38),(72,56),(61,56)],[(-4,38),(4,43),(5,56),(-4,56)],[(34,31),(44,41),(44,56),(34.5,56)],[(78,33),(90,40),(90,56),(78.5,56)]]
snow=[[(17,21),(23.4,30),(20,28.2),(17.5,33),(14,27.4),(9.6,31.6)],[(60,26),(66.2,33.4),(63,32),(60.4,36.4),(57.2,31.4),(53.2,33.4)],
      [(-4,38),(1.2,41.3),(-2.4,41.4),(-4,44.6),(-6.6,41.6),(-10,42.4)],[(78,33),(83.6,36.4),(80.2,36.4),(78.3,39.6),(76,36.4),(72.2,36.6)]]
blk=[(-18,56),(-6,49),(6,54),(18,45),(30,53),(40,48),(52,56),(62,49),(74,55),(90,48),(90,90),(-18,90)]
def ridge_y(x):
    for (x1,y1),(x2,y2) in zip(blk,blk[1:]):
        if x1<=x<=x2 and x2>x1: return y1+(y2-y1)*(x-x1)/(x2-x1)
    return 56
pines=[]
for x,h in [(-9,6),(-1,7),(10,7),(14,8.5),(25,7),(34,7.5),(44,7),(48,9),(57,6),(66,8),(70,6),(80,7),(84,9)]:
    y=ridge_y(x)+1; pines.append([(x,y-h),(x+3,y),(x-3,y)])
def qb(p0,p1,p2,n=40): return [((1-t)**2*p0[0]+2*(1-t)*t*p1[0]+t*t*p2[0],(1-t)**2*p0[1]+2*(1-t)*t*p1[1]+t*t*p2[1]) for t in [i/n for i in range(n+1)]]
ftop=qb((-18,59.5),(10,53.5),(36,58.5))+qb((36,58.5),(62,63.5),(90,55.5))
def field_y(x):
    for (x1,y1),(x2,y2) in zip(ftop,ftop[1:]):
        if x1<=x<=x2: return y1+(y2-y1)*(x-x1)/max(1e-6,(x2-x1))
    return 58
def in_trail(x,y):
    t=(y-field_y(44))/31.0
    if t<0: return False
    cx=44+7*math.sin(t*math.pi*1.1)-16*t**1.6
    return abs(x-cx)<1.3+7.5*t
dots={INK:[],RED:[],YEL:[]}
PITCH=1.5; row=0; y=-18.0
while y<=90:
    x=-18.0+(PITCH/2 if row%2 else 0)
    while x<=90:
        px=x+random.uniform(-.14,.14); py=y+random.uniform(-.14,.14); r=random.random()
        if py>field_y(px):
            if not in_trail(px,py):
                depth=min(1,(py-field_y(px))/26)
                c = INK if r<0.02+0.05*depth else (RED if r<0.05+0.08*depth else YEL)
                dots[c].append((px,py,0.68))
        elif inpoly(px,py,blk) or any(inpoly(px,py,p) for p in pines):
            dots[RED if r<0.04 else INK].append((px,py,0.72))
        elif inpoly(px,py,red):
            if not any(inpoly(px,py,s) for s in snow):
                if any(inpoly(px,py,f) for f in faces):
                    d=min(1,max(0,(py-24)/30)); c=INK if r<0.10+0.24*d else RED
                else: c=YEL if r<0.07 else RED
                dots[c].append((px,py,0.68))
        else:
            d=math.hypot(px-SUN[0],py-SUN[1])
            if d<13.4: pass                                    # sun + halo are drawn as rings below
            elif d<24:
                f=1-(d-12.6)/11.4
                if r<0.45+0.5*f: dots[YEL].append((px,py,0.28+0.22*f))
            elif r<0.45: dots[YEL].append((px,py,0.28))
        x+=PITCH
    y+=PITCH*0.866; row+=1
# sun: concentric rings of dots, a clear gap, then two halo rings
for rad,dr in [(0,.74),(1.5,.74),(3,.74),(4.5,.74),(6,.74),(7.4,.7),(10.4,.52),(12.2,.42)]:
    n=max(1,round(2*math.pi*rad/1.52)); off=random.random()
    for k in range(n):
        a=2*math.pi*(k+off)/n; dots[YEL].append((SUN[0]+rad*math.cos(a),SUN[1]+rad*math.sin(a),dr))
# a line of red dots along the ridge so the blank snow caps are enclosed
for (x1,y1),(x2,y2) in zip(red[:10],red[1:11]):
    L=math.hypot(x2-x1,y2-y1); n=max(1,int(L/1.35))
    for k in range(n): t=k/n; dots[RED].append((x1+(x2-x1)*t,y1+(y2-y1)*t,0.62))
O=18
def scene():
    out=f'<rect width="108" height="108" fill="{PAPER}"/>'
    for c in (YEL,RED,INK):
        out+=f'<g fill="{c}">'+"".join(f'<circle cx="{x+O:.2f}" cy="{y+O:.2f}" r="{r:.2f}"/>' for x,y,r in dots[c])+'</g>'
    return out
L=scene()
open("icon_full.svg","w").write(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108" width="432" height="432">{L}</svg>')
def view(x,y,size,clip):
    s=size/72
    return f'<g transform="translate({x},{y})"><g clip-path="url(#{clip}{size})"><g transform="scale({s}) translate(-18,-18)">{L}</g></g></g>'
defs=''.join(f'<clipPath id="sq{z}"><rect width="{z}" height="{z}" rx="{z*0.25}"/></clipPath><clipPath id="ci{z}"><circle cx="{z/2}" cy="{z/2}" r="{z/2}"/></clipPath>' for z in (300,200,64))
open("zetaframe_icon.svg","w").write(f'<svg xmlns="http://www.w3.org/2000/svg" width="900" height="340" viewBox="0 0 900 340"><defs>{defs}</defs><rect width="900" height="340" fill="#7DBB2E"/>{view(20,20,300,"sq")}{view(350,70,200,"ci")}{view(590,40,64,"sq")}{view(690,40,64,"ci")}<text x="590" y="140" font-family="DejaVu Sans" font-size="15" fill="#fff">actual home-screen size</text></svg>')
print({k:len(v) for k,v in dots.items()})
