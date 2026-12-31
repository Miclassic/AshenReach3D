#!/usr/bin/env python3
# Ella Engine — tools/art_studies/ella_bust_study01.py  ·  v3
# Bust Study 01: original elder character, painterly direction (ella.painterly v0.2.0).
# v4: corrected eye depth, true glTF node hierarchy and binary validation hex locks + short wisps, faceted plinth, planar face zones,
#     geometric furrows (forehead/glabella/crow's feet/under-eye/mouth), neck tendons,
#     head split into 4 patches so furrows resolve within GlbImporter index limits.
# Deterministic: seed 730142. Requires: numpy.
# Reference (style principles only): (c) 2017 ZeniMax/Arkane; sculpt Arkane; texturing M. M. Dragan.
import json, os, struct, sys, zipfile
import numpy as np

SEED = 730142
rng = np.random.default_rng(SEED)
CEN = np.array([0.0, 0.235, 0.005]); RAD = np.array([0.075, 0.118, 0.088])

def wrap(a): return (a + np.pi) % (2*np.pi) - np.pi
def g(u, v, uc, vc, su, sv):
    du = wrap(u - uc); return np.exp(-(du/su)**2 - ((v-vc)/sv)**2)
def plat(u, v, uc, vc, su, sv):                      # plateau: flat top, sharp falloff
    du = wrap(u - uc); t = 1 - (du/su)**2 - ((v-vc)/sv)**2
    return np.clip(t*2.2, 0, 1)

# (amp_m, uc, vc, su, sv, kind)  kind: 'g' gauss · 'p' planar plateau
FEAT = [( .0055,0,.235,.60,.085,'g'), (.0038,.26,.245,.17,.05,'p'), (.0038,-.26,.245,.17,.05,'p'),
 (-.0022,0,.20,.045,.06,'g'), (-.0125,.30,.075,.155,.105,'g'), (-.0125,-.30,.075,.155,.105,'g'),
 (.0042,.30,.185,.20,.055,'p'), (.0042,-.30,.185,.20,.055,'p'), (.0034,.30,-.045,.18,.06,'p'),
 (.0034,-.30,-.045,.18,.06,'p'), (.0085,.60,.02,.17,.115,'g'), (.0085,-.60,.02,.17,.115,'g'),
 (-.0105,.52,-.42,.185,.19,'g'), (-.0105,-.52,-.42,.185,.19,'g'), (-.004,.78,.38,.16,.14,'g'),
 (-.004,-.78,.38,.16,.14,'g'), (.0165,0,-.335,.105,.085,'g'), (-.0028,0,-.235,.07,.045,'g'),
 (.0068,.135,-.375,.07,.06,'g'), (.0068,-.135,-.375,.07,.06,'g'), (-.003,.075,-.415,.04,.03,'g'),
 (-.003,-.075,-.415,.04,.03,'g'), (-.0035,0,-.465,.09,.04,'g'), (.0052,0,-.565,.20,.048,'g'),
 (-.0042,0,-.607,.185,.026,'g'), (.0048,0,-.655,.16,.046,'g'), (-.0042,.235,-.615,.05,.05,'g'),
 (-.0042,-.235,-.615,.05,.05,'g'), (-.003,.27,-.76,.05,.10,'g'), (-.003,-.27,-.76,.05,.10,'g'),
 (-.0032,0,-.80,.14,.05,'g'), (.0095,0,-1.0,.17,.12,'p'), (.0035,0,.46,.5,.16,'p'), (.004,np.pi,.10,.6,.3,'g')]
# (ua,va, ub,vb, um, amp, sigma) — geometric furrows
CREASES = [
 (.155,-.40, .295,-.66, .225, -.0036,.032), (-.155,-.40, -.295,-.66, -.225, -.0036,.032),  # nasolabial
 (-.34,.335, -.02,.365, 0, -.0020,.020), (.02,.365, .34,.335, 0, -.0020,.020),             # forehead 1
 (-.30,.295, -.02,.318, 0, -.0016,.018), (.02,.318, .30,.295, 0, -.0016,.018),             # forehead 2
 (-.055,.19, -.035,.30, -.045, -.0024,.016), (.055,.19, .035,.30, .045, -.0024,.016),      # glabella
 (.44,.13, .56,.09, .50, -.0012,.014), (-.44,.13, -.56,.09, -.50, -.0012,.014),            # crow's feet
 (.46,.165, .58,.155, .52, -.0010,.012), (-.46,.165, -.58,.155, -.52, -.0010,.012),
 (.18,.09, .40,.075, .29, -.0016,.018), (-.18,.09, -.40,.075, -.29, -.0016,.018),          # under-eye
 (.20,-.63, .26,-.72, .23, -.0018,.020), (-.20,-.63, -.26,-.72, -.23, -.0018,.020)]        # mouth corners

def disp(u, v):
    d = 0.009*np.exp(-(wrap(u)/.095)**2)*np.exp(-((v+.07)/.26)**2)   # nose bridge
    neg = np.zeros_like(u)
    for a, uc, vc, su, sv, kind in FEAT:
        t = a*(plat(u,v,uc,vc,su,sv) if kind=='p' else g(u,v,uc,vc,su,sv))
        d = d + t; neg = neg + np.minimum(t, 0)
    for ua, va, ub, vb, um, amp, sig in CREASES:
        du = wrap(u - um); ax, ay = ua-um, va; bx, by = ub-um, vb
        abx, aby = bx-ax, by-ay; L2 = abx*abx+aby*aby
        t = np.clip(((du-ax)*abx+(v-ay)*aby)/L2, 0, 1)
        dist = np.hypot(du-(ax+t*abx), v-(ay+t*aby))
        c = amp*np.exp(-(dist/sig)**2); d = d + c; neg = neg + c
    return d, neg

def head_surface(u, v):
    u, v = np.asarray(u), np.asarray(v)
    d = np.stack([np.sin(u)*np.cos(v), np.sin(v), np.cos(u)*np.cos(v)], -1)
    p = d / np.sqrt(np.sum((d/RAD)**2, -1))[..., None]
    dd, neg = disp(u, v); p = p + dd[..., None]*d
    t = np.clip((-.15-v)/.9, 0, 1); s = t*t*(3-2*t)
    p[..., 0] *= (1-.28*s)
    return p + CEN, d, neg

def grid_faces(nu, nv):
    f = []
    for j in range(nv):
        for i in range(nu):
            a, b = j*(nu+1)+i, j*(nu+1)+i+1; c, e = (j+1)*(nu+1)+i, (j+1)*(nu+1)+i+1
            f += [(a, c, b), (b, c, e)]
    return np.array(f)

def patch(nu, nv, u0, u1, v0, v1):                   # inclusive bounds -> seams match
    U, V = np.meshgrid(np.linspace(u0,u1,nu+1), np.linspace(v0,v1,nv+1))
    p, d, neg = head_surface(U.ravel(), V.ravel())
    return p, grid_faces(nu,nv), U.ravel(), V.ravel(), neg

def sphere(nu, nv, radii, center):
    us = -np.pi + 2*np.pi*np.arange(nu)/nu; vs = -np.pi/2 + np.pi*np.arange(nv+1)/nv
    U, V = np.meshgrid(us, vs); d = np.stack([np.sin(U)*np.cos(V), np.sin(V), np.cos(U)*np.cos(V)], -1)
    v = (d*radii).reshape(-1,3) + center; f = []
    for j in range(nv):
        for i in range(nu):
            a, b = j*nu+i, j*nu+(i+1)%nu; c, e = (j+1)*nu+i, (j+1)*nu+(i+1)%nu
            f += [(a, c, b), (b, c, e)]
    return v, np.array(f), d.reshape(-1,3), U.ravel(), V.ravel()

def sweep(P, w, h, ring=8, twist=0.0):
    P = np.asarray(P); K = len(P); T = np.gradient(P, axis=0)
    T /= np.linalg.norm(T, axis=1)[:, None]; verts = []
    for k in range(K):
        ref = np.array([0.,1.,0.])
        if abs(T[k] @ ref) > .92: ref = np.array([1.,0.,0.])
        N = ref - (ref @ T[k])*T[k]; N /= np.linalg.norm(N); B = np.cross(T[k], N)
        th = 2*np.pi*np.arange(ring)/ring + twist*k/(K-1)
        verts.append(P[k] + N[None,:]*w[k]*np.cos(th)[:,None] + B[None,:]*h[k]*np.sin(th)[:,None])
    v = np.concatenate(verts); f = []
    for k in range(K-1):
        for i in range(ring):
            a, b = k*ring+i, k*ring+(i+1)%ring; c, e = (k+1)*ring+i, (k+1)*ring+(i+1)%ring
            f += [(a, b, c), (b, e, c)]
    c0, c1 = len(v), len(v)+1; v = np.vstack([v, P[0], P[-1]])
    for i in range(ring):
        f += [(c0, (i+1)%ring, i), (c1, (K-1)*ring+i, (K-1)*ring+(i+1)%ring)]
    return v, np.array(f)

def bezier(p0, p1, p2, p3, k=20):
    t = np.linspace(0,1,k)[:,None]
    return (1-t)**3*p0 + 3*(1-t)**2*t*p1 + 3*(1-t)*t**2*p2 + t**3*p3

def clean(v, f, closed=True):
    a = np.linalg.norm(np.cross(v[f[:,1]]-v[f[:,0]], v[f[:,2]]-v[f[:,0]]), axis=1)
    f = f[a > 1e-14]
    n = np.cross(v[f[:,1]]-v[f[:,0]], v[f[:,2]]-v[f[:,0]])
    if closed:
        sign = np.einsum('ij,ij->i', v[f[:,0]], n).sum()
    else:                                            # open patch: orient radially from head center
        fc = v[f].mean(1); sign = np.einsum('ij,ij->i', n, fc-CEN).sum()
    return v, (f[:,::-1] if sign < 0 else f)

PARTS = {}
def add(pid, v, f, col, mat, parent, role, rough, metal=0.0, closed=True):
    v, f = clean(v, f, closed)
    if len(f) == 0: return
    PARTS[pid] = dict(v=v, f=f, col=np.broadcast_to(col,(len(v),3)).copy(),
                      mat=mat, parent=parent, role=role, rough=rough, metal=metal)

G1, G2 = rng.random((16,24)), rng.random((16,24))
def gridnoise(G, u, vv):
    x = (u+np.pi)/(2*np.pi)*23; y = (vv+np.pi/2)/np.pi*15
    x0, y0 = x.astype(int)%24, y.astype(int)%16; fx, fy = x%1, y%1
    return (G[y0,x0]*(1-fx)*(1-fy) + G[y0,(x0+1)%24]*fx*(1-fy)
            + G[(y0+1)%16,x0]*(1-fx)*fy + G[(y0+1)%16,(x0+1)%24]*fx*fy)

def paint_head(U, V, neg):
    col = np.tile(np.array([.80,.64,.54]), (len(U),1))
    col *= (1 + .10*(gridnoise(G1,U,V)-.5))[:,None]
    red = .45*(g(U,V,.55,-.18,.32,.30)+g(U,V,-.55,-.18,.32,.30)) + .55*g(U,V,0,-.32,.16,.22)
    col = col*(1-red[:,None]*.5) + np.array([.72,.45,.40])*red[:,None]*.5
    sh = np.clip(-neg*40,0,1)*.5
    col = col*(1-sh[:,None]) + np.array([.55,.53,.56])*sh[:,None]
    teal = (g(U,V,.30,.16,.18,.07)+g(U,V,-.30,.16,.18,.07))*(V>.09)
    col = col*(1-teal[:,None]*.55) + np.array([.42,.60,.55])*teal[:,None]*.55
    lip = g(U,V,0,-.61,.20,.075)
    col = col*(1-lip[:,None]*.7) + np.array([.62,.44,.42])*lip[:,None]*.7
    col[gridnoise(G2,U,V) > .86] *= .92
    return np.clip(col,0,1)

# ---- HEAD: 4 patches (front dense enough to resolve furrows; seams share vertices) ----
def add_head_patch(pid, nu, nv, u0, u1, v0, v1, parent, role, makeup=None):
    v, f, U, V, neg = patch(nu, nv, u0, u1, v0, v1)
    col = paint_head(U, V, neg)
    Uc, Vc = U[f].mean(1), V[f].mean(1)
    keep = np.ones(len(f), bool)
    if makeup == 'teal':
        teal_c = (g(Uc,Vc,.30,.16,.18,.07)+g(Uc,Vc,-.30,.16,.18,.07))*(Vc>.09)
        m = teal_c > .30
        add('eyeshadow_r', v, f[m & (Uc>0)], col, 'eyeshadow', pid, 'right_eyeshadow', .5, closed=False)
        add('eyeshadow_l', v, f[m & (Uc<=0)], col, 'eyeshadow', pid, 'left_eyeshadow', .5, closed=False)
        keep = ~m
    elif makeup == 'lips':
        m = g(Uc,Vc,0,-.61,.20,.075) > .38
        add('lips', v, f[m], col, 'lips', pid, 'lips', .45, closed=False)
        keep = ~m
    add(pid, v, f[keep], col, 'skin', parent, role, .62, closed=False)

add_head_patch('head_front_upper', 88, 60, -np.pi/2, np.pi/2, 0, np.pi/2, 'neck', 'head', 'teal')
add_head_patch('head_front_lower', 88, 60, -np.pi/2, np.pi/2, -np.pi/2, 0, 'head_front_upper', 'head_jaw', 'lips')
add_head_patch('head_back_upper', 64, 40, np.pi/2, 3*np.pi/2, 0, np.pi/2, 'head_front_upper', 'head_back')
add_head_patch('head_back_lower', 64, 40, np.pi/2, 3*np.pi/2, -np.pi/2, 0, 'head_back_upper', 'head_back')

# ---- NECK + FACETED PLINTH ----
prof = [(.145,.040),(.125,.041),(.095,.043),(.065,.047),(.04,.054),(.025,.068),(0,.092),(-.01,.115)]
th = 2*np.pi*np.arange(48)/48; rings = []
for y, r0 in prof:
    r = r0*(1 + .06*np.exp(-(wrap(th-.55)/.22)**2)*np.exp(-((y-.07)/.05)**2)
              + .06*np.exp(-(wrap(th+.55)/.22)**2)*np.exp(-((y-.07)/.05)**2))
    z = .012*(y+.01)/.155 - .005
    rings.append(np.stack([1.15*r*np.sin(th), np.full(48,y), .9*r*np.cos(th)+z], -1))
vn = np.concatenate(rings); fn = []
for k in range(len(prof)-1):
    for i in range(48):
        a, b = k*48+i, k*48+(i+1)%48; c, e = (k+1)*48+i, (k+1)*48+(i+1)%48
        fn += [(a,b,c),(b,e,c)]
c0, c1 = len(vn), len(vn)+1
vn = np.vstack([vn, [0,prof[0][0],.012*(prof[0][0]+.01)/.155-.005], [0,prof[-1][0],-.005]])
for i in range(48):
    fn += [(c0,i,(i+1)%48), (c1,7*48+(i+1)%48,7*48+i)]
add('neck', vn, np.array(fn), np.array([.78,.62,.53]), 'skin', 'bust_base', 'neck', .62)

n = 8; thp = 2*np.pi*np.arange(n)/n + np.pi/8
prings = [(.025,.138), (.010,.150), (-.010,.128)]
vp = np.concatenate([np.stack([r*np.sin(thp), np.full(n,y), r*np.cos(thp)], -1) for y,r in prings])
fp = []
for k in range(len(prings)-1):
    for i in range(n):
        a, b = k*n+i, k*n+(i+1)%n; c, e = (k+1)*n+i, (k+1)*n+(i+1)%n
        fp += [(a,b,c),(b,e,c)]
t0, b0 = len(vp), len(vp)+1
vp = np.vstack([vp, [0,prings[0][0],0], [0,prings[-1][0],0]])
for i in range(n):
    fp += [(t0,(i+1)%n,i), (b0,2*n+i,2*n+(i+1)%n)]
add('bust_base', vp, np.array(fp), np.array([.07,.08,.12]), 'bust_cut', None, 'bust_cut', .9)

for s, tag in [(1,'r'), (-1,'l')]:                   # neck tendons
    P = bezier([s*.020,.138,.028], [s*.026,.100,.040], [s*.034,.060,.046], [s*.042,.012,.044], k=10)
    w = np.linspace(.0048,.0030,10)
    vt, ft = sweep(P, w, w*.7, ring=6)
    add('tendon_'+tag, vt, ft, np.array([.76,.60,.51]), 'skin', 'neck', 'neck_tendon', .62)

# ---- EARS / EYES / BROWS ----
for s, tag in [(1,'r'), (-1,'l')]:
    ve, fe, de, _, _ = sphere(16, 12, [.010,.026,.016], [0,0,0])
    lu = np.arctan2(de[:,2], de[:,0]*s); lv = np.arcsin(np.clip(de[:,1],-1,1))
    ve += de*(-.0045*np.exp(-(lu/.75)**2-(lv/.65)**2)*(de[:,0]*s>.25))[:,None]
    a = s*.28; ve = ve @ np.array([[np.cos(a),0,-np.sin(a)],[0,1,0],[np.sin(a),0,np.cos(a)]])
    ve += [s*.0745,.232,-.006]
    add('ear_'+tag, ve, fe, np.array([.76,.55,.48]), 'skin', 'head_front_upper',
        'right_ear' if s>0 else 'left_ear', .62)
    vy, fy, dy, _, _ = sphere(20, 14, [.0122]*3, [s*.0285,.2450,.0940])
    ang = np.arccos(np.clip(dy[:,2],-1,1)); cy = np.tile([.80,.78,.75], (len(vy),1))
    cy[ang<.42] = [.47,.53,.55]; cy[(ang>.36)&(ang<.46)] *= .8; cy[ang<.16] = [.06,.06,.07]
    angc = ang[fy].mean(1); side = 'right' if s>0 else 'left'
    add('eye_'+tag, vy, fy[angc>=.46], cy, 'eye', 'head_front_upper', side+'_eye', .25)
    add('iris_'+tag, vy, fy[(angc<.46)&(angc>=.16)], cy, 'iris', 'eye_'+tag, side+'_iris', .15)
    add('pupil_'+tag, vy, fy[angc<.16], cy, 'pupil', 'iris_'+tag, side+'_pupil', .1)
    # Separate sculpted lid rolls follow the eye aperture and overlap the eyeball rim.
    a = np.linspace(0,np.pi,18)
    upper = np.stack([s*(.0285+.0120*np.cos(a)), .2450+.0062*np.sin(a),
                      .1010+.0008*np.sin(a)],axis=1)
    lower = np.stack([s*(.0285+.0116*np.cos(a)), .2450-.0048*np.sin(a),
                      .1005+.0004*np.sin(a)],axis=1)
    for lid_name, curve, width in [('upper',upper,.0023),('lower',lower,.0018)]:
        lid_v,lid_f=sweep(curve,np.full(len(curve),width),np.full(len(curve),width*.65),ring=8)
        add(f'eyelid_{lid_name}_{tag}',lid_v,lid_f,np.array([.78,.61,.53]),'skin',
            'head_front_upper',side+'_'+lid_name+'_eyelid',.58)
    t = np.linspace(0,1,12); pb, db, _ = head_surface(s*(.10+.42*t), .225+.055*np.sin(np.pi*t)+.012*t)
    vbr, fbr = sweep(pb + db*.0035, .0032*(1-.35*t), .0032*(1-.35*t)*.55)
    add('brow_'+tag, vbr, fbr, np.array([.28,.25,.22]), 'hair', 'head_front_upper', side+'_brow', .55)

# ---- HAIR: scalp shell with hairline, chiseled hex locks, wisps, bun ----
HAIR = {'base':[.30,.26,.22], 'mid':[.42,.38,.33], 'silver':[.60,.58,.54]}
vs, fs, ds, Us, Vs = sphere(24, 16, RAD*1.035, CEN)
Ucf, Vcf = Us[fs].mean(1), Vs[fs].mean(1); c = np.cos(Ucf)
hairline = 0.12 + np.where(c >= 0, 0.30*c, 0.57*c)
add('scalp', vs, fs[Vcf > hairline], np.array(HAIR['base'])*.9, 'hair', 'head_front_upper', 'hair_scalp', .55, closed=False)
vm, fm, _, _, _ = sphere(24, 16, [.052,.046,.042], [0,.318,-.066]); add('hair_back', vm, fm, np.array(HAIR['base']), 'hair', 'head_back_upper', 'hair_back', .55)
vu, fu, _, _, _ = sphere(20, 14, [.034,.028,.031], [0,.352,-.080]); add('bun', vu, fu, np.array(HAIR['mid']), 'hair', 'hair_back', 'hair_bun', .55)

locks = []
for i, u0 in enumerate([-.48,-.30,-.12,.06,.24,.40,.54]):
    p0, d0, _ = head_surface(u0, .52); p0 = p0 + d0*.004
    dx = -.030-.02*rng.random() if i < 5 else .010
    xb = (rng.random()-.5)*.04; hv = (rng.random()-.5)*.024
    P = bezier(p0, p0+[dx,.042,-.028], [xb*.6+dx*.5,.372+hv,-.055], [xb,.332,-.092])
    w0 = .017+(rng.random()-.5)*.008; tt = np.linspace(0,1,20)
    pal = HAIR['silver'] if i in (1,2,4) else HAIR['mid' if i%2 else 'base']
    locks.append((P, w0*(1-.55*tt), pal, (rng.random()-.5), 'scalp'))
for s in (1,-1):
    for j in range(3):
        P = bezier([s*.068,.288-.012*j,.022], [s*.080,.330,-.008], [s*.066,.345,-.058], [s*.024,.332-.01*j,-.090])
        tt = np.linspace(0,1,20); pal = HAIR['silver'] if j==0 else HAIR['base']
        locks.append((P, .016*(1-.5*tt), pal, (rng.random()-.5)*.6, 'scalp'))
for s in (1,-1):                                     # temple wisps
    for j in range(4):
        u0 = s*(0.55+0.06*j); v0 = 0.34-0.05*j
        p0, d0, _ = head_surface(u0, v0); p0 = p0 + d0*.004
        P = bezier(p0, p0+[s*.004,-.030,-.010], [s*.070,.250-.02*j,-.030], [s*.062,.205-.02*j,-.052], k=12)
        tt = np.linspace(0,1,12); w0 = .011+(rng.random()-.5)*.004
        pal = HAIR['silver'] if j==1 else HAIR['base']
        locks.append((P, w0*(1-.6*tt), pal, (rng.random()-.5)*.8, 'scalp'))
for x0 in (-.035, 0, .035):                          # nape wisps
    p0, d0, _ = head_surface(np.pi+x0*2, -.30); p0 = p0 + d0*.004
    P = bezier(p0, p0+[0,-.030,-.008], [x0*.8,.150,-.082], [x0*.7,.118,-.070], k=12)
    tt = np.linspace(0,1,12)
    locks.append((P, .012*(1-.5*tt), HAIR['base'], (rng.random()-.5)*.6, 'hair_back'))
for i, (P, w, pal, tw, par) in enumerate(locks):
    vl, fl = sweep(P, w, w*.55, ring=6, twist=tw)    # hex cross-section = chiseled
    t = np.repeat(np.linspace(0,1,len(P)), 6); t = np.append(t, [0,1])
    cl = np.array(pal)[None,:]*(0.82+0.26*t)[:,None]
    add(f'lock_{i:02d}', vl, fl, np.clip(cl,0,1), 'hair', par, 'hair_lock', .55, .05)

# ---- GLB writer: per-part PBR materials and a true node hierarchy ----
bin_chunks=[]; views=[]; accessors=[]; meshes_j=[]; nodes_j=[]; materials_j=[]
mat_cache={}; offset=0
def pad4(b):
    r=len(b)%4; return b+b'\x00'*(4-r) if r else b
def add_view(data, target):
    global offset
    data=pad4(data); views.append({"buffer":0,"byteOffset":offset,"byteLength":len(data),"target":target})
    bin_chunks.append(data); offset+=len(data); return len(views)-1
def add_acc(view, ctype, atype, count, mn=None, mx=None, normalized=False):
    a={"bufferView":view,"componentType":ctype,"count":count,"type":atype}
    if mn is not None: a["min"]=mn; a["max"]=mx
    if normalized: a["normalized"]=True
    accessors.append(a); return len(accessors)-1
tot=0; qa={}
for pid, P in PARTS.items():
    v, f = P['v'], P['f']; vf = v[f].reshape(-1,3)
    n = np.cross(vf[1::3]-vf[0::3], vf[2::3]-vf[0::3])
    n /= np.maximum(np.linalg.norm(n,axis=1)[:,None],1e-12); nf = np.repeat(n,3,0)
    cf = P['col'][f].reshape(-1,3)*np.repeat(1+.06*(rng.random(len(f))-.5),3)[:,None]
    cu8 = np.clip(cf*255,0,255).astype(np.uint8)
    rgba = np.hstack([cu8, np.full((len(cu8),1),255,np.uint8)])
    idx = np.arange(len(vf), dtype=np.uint32)
    assert len(idx) <= 32768 and len(vf) <= 65536, pid
    mean_col = cf.mean(0)
    mkey = (P['mat'], tuple(mean_col.round(3)), P['rough'], P['metal'])
    if mkey not in mat_cache:
        materials_j.append({"name":f"{pid}_mat","pbrMetallicRoughness":{
            "baseColorFactor":[float(x) for x in mean_col.round(4)]+[1.0],
            "metallicFactor":P['metal'],"roughnessFactor":P['rough']}})
        mat_cache[mkey]=len(materials_j)-1
    pv = add_acc(add_view(vf.astype('<f4').tobytes(),34962),5126,"VEC3",len(vf),vf.min(0).tolist(),vf.max(0).tolist())
    nv = add_acc(add_view(nf.astype('<f4').tobytes(),34962),5126,"VEC3",len(vf))
    iv = add_acc(add_view(idx.tobytes(),34963),5125,"SCALAR",len(idx))
    meshes_j.append({"name":pid,"primitives":[{"attributes":{"POSITION":pv,"NORMAL":nv},
                     "indices":iv,"material":mat_cache[mkey],"mode":4}]})
    qa[pid]={"triangles":len(f),"indices":len(idx)}; tot+=len(f)
bin_blob=b''.join(bin_chunks)
# Build a real glTF node tree from the same semantic parent IDs written to manifest.json.
part_ids=list(PARTS)
part_index={pid:i for i,pid in enumerate(part_ids)}
children={pid:[] for pid in part_ids}
roots=[]
for pid, part in PARTS.items():
    parent=part['parent']
    if parent is None:
        roots.append(part_index[pid])
    else:
        if parent not in part_index:
            raise ValueError(f'Part {pid} references missing parent node {parent}')
        children[parent].append(part_index[pid])
nodes_j=[{"name":pid,"mesh":i,"children":children[pid]} for i,pid in enumerate(part_ids)]
gltf={"asset":{"version":"2.0","generator":"ella_bust_study01 v4 (seed 730142)"},
      "scene":0,"scenes":[{"nodes":roots}],
      "nodes":nodes_j,"meshes":meshes_j,"materials":materials_j,
      "accessors":accessors,"bufferViews":views,"buffers":[{"byteLength":len(bin_blob)}]}
jb=json.dumps(gltf,separators=(',',':')).encode(); jb+=b' '*((4-len(jb)%4)%4)
bb=pad4(bin_blob)
glb=struct.pack('<4sII',b'glTF',2,12+8+len(jb)+8+len(bb))
glb+=struct.pack('<I4s',len(jb),b'JSON')+jb+struct.pack('<I4s',len(bb),b'BIN\x00')+bb
open('ella_bust_study_01.glb','wb').write(glb)

# ---- manifest + parameters ----
RU={'head_front_upper':'Голова · лицо','head_front_lower':'Голова · челюсть','head_back_upper':'Затылок верх',
    'head_back_lower':'Затылок низ','neck':'Шея','bust_base':'Гранёный срез','scalp':'Скальп','hair_back':'Масса волос',
    'bun':'Пучок','ear_r':'Ухо правое','ear_l':'Ухо левое','eye_r':'Глаз правый','eye_l':'Глаз левый',
    'iris_r':'Радужка правая','iris_l':'Радужка левая','pupil_r':'Зрачок правый','pupil_l':'Зрачок левый',
    'brow_r':'Бровь правая','brow_l':'Бровь левая','eyeshadow_r':'Тени правые','eyeshadow_l':'Тени левые','lips':'Губы',
    'tendon_r':'Тяж шеи правый','tendon_l':'Тяж шеи левый'}
parts=[{"id":pid,"glbNodeName":pid,"name":RU.get(pid,f'Прядь {pid.split("_")[-1]}'),
        "role":P['role'],"parentId":P['parent'],"editability":"hybrid"} for pid,P in PARTS.items()]
manifest={"format":"ella3d","schemaVersion":1,"name":"Bust Study 01 v3 — original elder character","parts":parts}
defaults={"edge_policy":"chamfer_soft","thickness_bias":1.0,"palette":"muted_warm_cold","wear_intensity":0.35,
          "head_to_body":6.7,"hand_scale":1.0,"face_planes":"planar_sculpt","silhouette_first":True}
core_override={"edge_policy":"hard","thickness_bias":1.15}
resolved=dict(defaults); resolved.update(core_override)
diagnostics=[f"ArtDirection default applied: {k}={v}" for k,v in defaults.items() if k not in core_override]
parameters={
 "generator":{"name":"ella_bust_study01.py","version":3,"seed":SEED,"date":"2026-12-31",
   "extras_not_in_profile_v0_2_0":{"brush_facet_jitter":0.06,"socket_depth_bias":1.2,"asymmetry":"seeded_locks",
     "lock_cross_section":"hex6","face_plateau_gain":2.2}},
 "recipe":{"seed":SEED,"center":CEN.tolist(),"radii":RAD.tolist(),
   "features":[[float(x) if isinstance(x,(int,float,np.floating)) else x for x in row] for row in FEAT],
   "creases":CREASES,"head_patches":{"front":[88,60],"back":[64,40]},"plinth_rings":prings},
 "art_direction":{"profile_id":"ella.painterly","version":"0.2.0","category":"character","seed":SEED,
   "resolved":resolved,"diagnostics":diagnostics,
   "note":"snapshot per ArtDirectionProfile.kt (main); head_to_body/hand_scale are schema defaults, N/A for bust"},
 "provenance":{"references":[{"source":"user-provided Dishonored 2 character sheet",
   "credit":"© 2017 ZeniMax Media Inc./Arkane Studios SAS; sculpt Arkane; texturing Mihaela Morozan Dragan",
   "usage":"style principles only; original character, original procedural geometry"}]},
 "qa":{"triangles":tot,"parts":len(parts),"per_part":qa,
   "limitations":["geometric medium-frequency furrows only; no pores/micro-wrinkles (needs sculpt+bake)",
     "Studio uses per-part baseColorFactor; vertex-color gradients are not imported, and painterly texture gradients need the texture pipeline",
     "neutral viewport lighting; warm/cool art lighting pending Lighting Art consumers","static bust, no rig", "COLOR_0 omitted because the current Ella GlbImporter does not consume vertex colors; Studio receives per-part PBR baseColorFactor"]}}
with zipfile.ZipFile('ella_bust_study_01.ella3d','w',zipfile.ZIP_DEFLATED) as z:
    z.writestr('scene.glb',glb)
    z.writestr('manifest.json',json.dumps(manifest,ensure_ascii=False,indent=1))
    z.writestr('parameters.json',json.dumps(parameters,ensure_ascii=False,indent=1))


# ---- validation gate: manifest + importer-compatible GLB limits ----
errs=[]
z=zipfile.ZipFile('ella_bust_study_01.ella3d'); names=z.namelist()
if len(names)!=len(set(names)): errs.append('duplicate archive paths')
if any(n not in {'scene.glb','manifest.json','parameters.json'} and not n.startswith('references/') for n in names): errs.append('unknown path')
if os.path.getsize('ella_bust_study_01.ella3d')>96*1024*1024: errs.append('archive too big')
man=json.loads(z.read('manifest.json'))
# Re-open the bytes just written: validate actual GLB chunks, accessor ranges and node/manifest hierarchy.
with zipfile.ZipFile('ella_bust_study_01.ella3d') as archive:
    raw=archive.read('scene.glb')
    try:
        magic, version, declared=struct.unpack_from('<4sII',raw,0)
        if magic != b'glTF' or version != 2 or declared != len(raw): raise ValueError('bad GLB header')
        json_len, json_kind=struct.unpack_from('<I4s',raw,12)
        if json_kind != b'JSON': raise ValueError('missing JSON chunk')
        actual=json.loads(raw[20:20+json_len].decode('utf-8').rstrip(' \x00'))
        bin_offset=20+json_len
        bin_len, bin_kind=struct.unpack_from('<I4s',raw,bin_offset)
        if bin_kind != b'BIN\x00' or bin_offset+8+bin_len > len(raw): raise ValueError('bad BIN chunk')
        binary=raw[bin_offset+8:bin_offset+8+bin_len]
        actual_views=actual['bufferViews']; actual_accessors=actual['accessors']
        component_bytes={5121:1,5123:2,5125:4,5126:4}
        arity={'SCALAR':1,'VEC2':2,'VEC3':3,'VEC4':4,'MAT4':16}
        for ai,a in enumerate(actual_accessors):
            view=actual_views[a['bufferView']]
            size=component_bytes[a['componentType']]*arity[a['type']]
            start=view.get('byteOffset',0)+a.get('byteOffset',0)
            end=start+a['count']*size
            if end > view.get('byteOffset',0)+view['byteLength'] or end > len(binary):
                raise ValueError(f'accessor {ai} out of bounds')
        actual_nodes=actual['nodes']; names_to_index={n['name']:i for i,n in enumerate(actual_nodes)}
        if len(names_to_index) != len(actual_nodes): raise ValueError('duplicate node names')
        parent_nodes={}
        for i,node in enumerate(actual_nodes):
            for child in node.get('children',[]):
                if child<0 or child>=len(actual_nodes) or child in parent_nodes:
                    raise ValueError('invalid or multiply-parented node')
                parent_nodes[child]=i
        visited=set()
        def visit_node(i,active):
            if i in active: raise ValueError('GLB node cycle')
            if i in visited: return
            visited.add(i)
            for child in actual_nodes[i].get('children',[]): visit_node(child,active|{i})
        for root in actual['scenes'][actual.get('scene',0)]['nodes']: visit_node(root,set())
        if len(visited) != len(actual_nodes): raise ValueError('unreachable GLB node')
        for part in man['parts']:
            ni=names_to_index[part['glbNodeName']]
            actual_parent=actual_nodes[parent_nodes[ni]]['name'] if ni in parent_nodes else None
            if actual_parent != part['parentId']:
                raise ValueError(f"parent mismatch for {part['id']}: {part['parentId']} != {actual_parent}")
        if any('COLOR_0' in primitive['attributes'] for mesh in actual['meshes'] for primitive in mesh['primitives']):
            raise ValueError('unsupported COLOR_0 attribute emitted')
    except Exception as exc:
        errs.append('binary GLB validation: '+str(exc))
if man.get('format')!='ella3d' or man.get('schemaVersion')!=1 or not man.get('name','').strip(): errs.append('manifest header')
ps=man['parts']
if not (1<=len(ps)<=256): errs.append('parts count')
ids=[p['id'] for p in ps]
if len(ids)!=len(set(ids)): errs.append('duplicate ids')
for p in ps:
    if not (p['id'].strip() and p['glbNodeName'].strip() and p['name'].strip()): errs.append('blank field '+p['id'])
    if p['editability'] not in {'parametric','mesh','hybrid'}: errs.append('editability '+p['id'])
    if p['parentId'] is not None and p['parentId'] not in ids: errs.append('missing parent '+p['id'])
    if p['parentId']==p['id']: errs.append('self parent '+p['id'])
byid={p['id']:p['parentId'] for p in ps}
for s0 in ids:
    seen=set(); cur=s0
    while cur is not None:
        if cur in seen: errs.append('cycle '+s0); break
        seen.add(cur); cur=byid[cur]
if len(glb)>64*1024*1024: errs.append('glb too big')
for m in meshes_j:
    for pr in m['primitives']:
        ai=accessors[pr['indices']]
        if ai['count']>32768 or ai['count']%3: errs.append('index limit '+m['name'])
        for a in pr['attributes'].values():
            if accessors[a]['count']>65536: errs.append('accessor limit '+m['name'])
if not (1<=len(meshes_j)<=256 and 1<=len(nodes_j)<=256): errs.append('mesh/node count')
node_names={n['name'] for n in nodes_j}
if any(p['glbNodeName'] not in node_names for p in ps): errs.append('glbNodeName mismatch')
if errs:
    print('VALIDATION FAILED:',errs); sys.exit(1)
print(f'ella_bust_study_01.ella3d v3 written · {tot} triangles · {len(parts)} parts · validation ALL GREEN')