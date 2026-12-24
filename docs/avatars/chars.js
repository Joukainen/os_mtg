const common=`
#ifndef LIPC
#define LIPC vec3(1.1,.62,.55)
#endif
#ifndef STUB
#define STUB 0.
#endif
#ifndef HOOD
#define HOOD .55
#endif
vec4 skin(vec3 p,vec3 base,float g,float f){ vec3 q=vec3(abs(p.x),p.yz); vec3 c=base*(.8+.4*g);
  c*=mix(vec3(1),vec3(1.22,.8,.7),.4*exp(-14.*dot(q-vec3(.36,-.14,.55),q-vec3(.36,-.14,.55)))+.6*exp(-40.*dot(p-vec3(0,-.17,.92),p-vec3(0,-.17,.92))));
  vec3 e=q-EYE; e.y-=e.x*(.22+FROWN); float ed=length(e.xy*vec2(1.,1.7)); c*=1.-HOOD*exp(-pow(ed/.21,4.)); c*=1.-.75*smoothstep(.035,.0,abs(e.y-.058*(1.-pow(abs(e.x)/.16,2.))-.006))*step(abs(e.x),.165)*step(.3,p.z);
  vec3 m=p-vec3(0,-.45,.72); m.y-=SMILE*m.x*m.x*2.2-.02*SMILE; float lip=smoothstep(1.25,.85,length(m.xy/vec2(.2,.1+.09*OPEN))); c=mix(c,c*LIPC,lip*step(.4,p.z)); c*=1.-.7*smoothstep(1.3,.6,length(m.xy/vec2(.21,.016)))*step(.5,p.z);
  float st=smoothstep(-.2,-.42,p.y)*smoothstep(-1.05,-.8,p.y)*(1.-lip); c=mix(c,c*vec3(.55,.56,.6),STUB*st*(.6+.8*f));
  float wr=smoothstep(.62,.9,sin(p.y*38.+5.*vn(p*vec3(4.,2.,1.))+3.*sin(p.x*5.))*.5+.5)*vn(p*6.+3.)*1.3*smoothstep(.36,.5,p.y)*smoothstep(.95,.7,p.y)+smoothstep(.7,.95,sin(e.y*60.+e.x*26.)*.5+.5)*smoothstep(.15,.2,e.x)*smoothstep(.32,.2,e.x)*step(abs(e.y),.12); c*=1.-.16*AGE*wr; return vec4(c,0.); }
vec4 eyeball(vec3 p,vec3 iris,float glow){ vec3 e=vec3(abs(p.x),p.yz)-EYE; vec2 d=e.xy-vec2(p.x>0.?-.012:.012,.012); float r=length(d);
  vec3 c=vec3(.5,.46,.42)*(1.-.75*smoothstep(.03,.15,abs(e.x)))*(1.-.6*smoothstep(-.01,.05,e.y)); c=mix(iris*(.5+1.1*smoothstep(.02,.06,r)),c,smoothstep(.064,.074,r)); c=mix(vec3(.008),c,smoothstep(.022,.03,r)); c=mix(vec3(1.3),c,smoothstep(.008,.016,length(d-vec2(-.022,.022)))); return vec4(mix(c,iris,glow*.8),glow*3.); }
float brows(vec3 p,float th){ vec3 q=vec3(abs(p.x),p.yz); return cap(q,vec3(.1,.205-FROWN*1.15,.765),vec3(.3,.29-FROWN*.2,.7),th,th*.9)*.9+.012*(fbm(p*vec3(40.,12.,20.))-.5); }
float brow2(vec3 p,float th){ vec3 q=vec3(abs(p.x),p.yz); return min(brows(p,th),cap(q,vec3(.3,.29-FROWN*.2,.7),vec3(.47,.25,.53),th*.9,th*.35)); }
vec3 turned(vec3 p){ p.y+=.0; p.xz*=rot(TURN); p.yz*=rot(-.06); return p; }
float crop(vec3 p,float line){ return ell(p-vec3(0,.04+line+.05*(vn(p*vec3(7.,1.,1.))-.5),.8),vec3(.57,.68,.78)); }
`;
const base={COLD:"vec3(.09,.24,.42)",WARM:"vec3(1.,.33,.07)",KEY:"vec3(.86,.93,1.)",BACK:"backdrop"};
const plain="vec3 front(vec2 u){ return vec3(0); }";
window.CHARS={
gravehook:{seed:3.1,def:{...base,COLD:"vec3(.17,.13,.36)",WARM:"vec3(.62,.2,.42)",JAW:"1.05",FROWN:".11",AGE:"1.",TURN:".22",STUB:".7"},code:common+`
vec2 map(vec3 w){ vec3 p=turned(w); float f=face(p);
  float bone=face(p*vec3(1.05,1.,1.03))+.02; bone=smax(bone,-ell(p-vec3(-.265,.04,.72),vec3(.19,.16,.28)),.05); bone=smax(bone,-ell(p-vec3(-.03,-.14,.9),vec3(.075,.12,.14)),.03); bone=smax(bone,-ell(p-vec3(-.45,-.38,.5),vec3(.13,.2,.2)),.12);
  float teeth=1e3; for(int i=zero;i<4;i++){ float x=-.035-.075*float(i),z=.035*float(i)*float(i)*.4; teeth=min(teeth,min(box(p-vec3(x,-.395,.745-z),vec3(.034,.058,.05),.022),box(p-vec3(x,-.51,.735-z),vec3(.032,.05,.05),.022))); }
  float edge=.02*sin(p.y*17.)+.05*(vn(p*9.)-.5)-.01; vec2 r=p.x<edge?U(vec2(bone,6.),vec2(teeth,9.)):vec2(f,1.); r.x=smax(r.x,-(abs(p.x-edge)-.008),.02);
  r=U(r,p.x>0.?vec2(length(p-EYE)-.16,2.):vec2(length(p-vec3(-.265,.04,.56))-.055,7.)); if(p.x>0.) r=U(r,vec2(brow2(p,.038),3.));
  float hair=ell(p-vec3(0,.44,-.12),vec3(.74,.75,.88))+.06*(strands(p+vec3(0,0,p.y*.5),15.)-.5); hair=smax(hair,-crop(p,.02),.06); r=U(r,vec2(hair,3.));
  r=U(r,vec2(torso(w,1.12)+.05*(fbm(w*2.6)-.5),4.));
  vec3 q=vec3(abs(w.x),w.yz); float R=length((w.xz-vec2(0,-.2))/vec2(1.,.8)); float col=abs(R-(.6+.38*(w.y+1.36)))-.03; col=max(col,w.y+.56-.55*q.x-.25*max(-w.z,0.)); col=max(col,-w.y-2.); if(w.z>-.2) col=max(col,.3+.3*max(w.y+1.7,0.)-q.x); r=U(r,vec2(col*.55,8.));
  vec3 k=w-vec3(-.98,-1.0,.7); r=U(r,vec2(cap(k,vec3(0,-1.,0),vec3(0,-.1,0),.07,.055)+.01*sin(k.y*60.),12.));
  vec3 a=k-vec3(.24,.2,0.); float an=atan(a.y,a.x); float ho=an>-1.2||an<-3.1?torus(a,.24,.045+.0*an):length(a-.24*vec3(cos(-1.2),sin(-1.2),0.))-.03; ho=min(ho,cap(k,vec3(0,-.14,0),vec3(0,.2,0),.05,.045)); r=U(r,vec2(ho*.8,5.));
  return r; }
vec4 material(float m,vec3 w,vec3 n,float g,float f){ vec3 p=turned(w); if(m<1.5) return skin(p,vec3(.5,.37,.3),g,f); if(m<2.5) return eyeball(p,vec3(.3,.16,.5),0.); if(m<3.5) return vec4(vec3(.028,.024,.034)*(.5+g),0.); if(m<4.5) return vec4(vec3(.07,.055,.08)*(.5+g),0.); if(m<5.5) return vec4(.5,.53,.58,0.);
  if(m<6.5) return vec4(mix(vec3(.6,.52,.38),vec3(.17,.1,.06),smoothstep(.48,.75,g)*.85),0.); if(m<7.5) return vec4(.42,.12,1.,1.8); if(m<8.5) return vec4(vec3(.24,.03,.08)*(.4+1.2*g),0.); if(m<9.5) return vec4(vec3(.6,.5,.32)*(.6+.6*g),0.); return vec4(vec3(.15,.08,.04)*(.5+g),0.); }
vec3 front(vec2 u){ float s=fbm(vec3(u*2.4+vec2(0,-.3),4.)); return vec3(.2,.1,.32)*pow(s,3.)*smoothstep(-.2,-1.1,u.y+.4*s)*1.6+vec3(.45,.2,.9)*.16*exp(-10.*length(u-vec2(-.12,.26))); }`},
dawnfist:{seed:11.4,def:{...base,COLD:"vec3(.2,.26,.34)",WARM:"vec3(1.,.55,.14)",KEY:"vec3(1.,.92,.78)",JAW:"1.08",FROWN:".09",AGE:".5",TURN:"-.16",BACK:"sun",STUB:".25",LIPC:"vec3(1.,.66,.62)"},code:`vec3 sun(vec2 u);`+common+`
vec2 map(vec3 w){ vec3 p=turned(w); vec2 r=vec2(face(p),1.); r=U(r,vec2(length(vec3(abs(p.x),p.yz)-EYE)-.16,2.)); r=U(r,vec2(brow2(p,.042),3.));
  float hair=ell(p-vec3(0,.43,-.12),vec3(.72,.73,.87))+.04*(vn(p*19.)-.5)+.03*(vn(p*38.)-.5); hair=smax(hair,-crop(p,.02),.04); r=U(r,vec2(hair,3.));
  vec3 h=w-vec3(0,.12,-.8); r=U(r,vec2(torus(h,1.06,.05),5.));
  float b=torso(w,1.22); r=U(r,vec2(b,1.)); vec3 q=vec3(abs(w.x),w.yz); float tun=max(b-.05-.03*(fbm(w*3.)-.5),q.x-.92); tun=max(tun,-(ell(w-vec3(0,-1.12,.35),vec3(.38,.38,.5)))); r=U(r,vec2(tun*.8,4.));
  vec3 k=vec3(q.x-.92,w.y+1.02,w.z-.85); k.xy*=rot(.12); float fi=fist(k); { float a=fract((k.y+k.x*.35)*7.5); fi+=.014*a*smoothstep(.3,.05,k.y)-.004; } r=U(r,vec2(fi*.85,8.)); return r; }
vec4 material(float m,vec3 w,vec3 n,float g,float f){ vec3 p=turned(w); if(m<1.5) return skin(p,vec3(.27,.145,.085),g,f); if(m<2.5) return eyeball(p,vec3(.35,.17,.05),0.); if(m<3.5) return vec4(vec3(.022,.016,.013)*(.5+g),0.); if(m<4.5) return vec4(vec3(.6,.52,.38)*(.5+.8*g),0.); if(m<5.5) return vec4(.95,.6,.17,.55); return vec4(vec3(.72,.62,.46)*(.55+.7*g),.25); }
vec3 sun(vec2 u){ vec2 v=u-vec2(0,.3); float a=atan(v.y,v.x),r=length(v); float ray=pow(fbm(vec3(cos(a)*3.,sin(a)*3.,5.)),2.); return backdrop(u)*.55+vec3(1.,.58,.16)*(.75*exp(-2.1*r)+ray*1.5*exp(-1.3*r)); }
vec3 front(vec2 u){ return vec3(1.,.55,.14)*(.5*exp(-5.*length(u-vec2(-.65,-.5)))+.5*exp(-5.*length(u-vec2(.65,-.5)))); }`},
undertow:{seed:7.7,def:{...base,COLD:"vec3(.05,.3,.42)",WARM:"vec3(.95,.42,.22)",JAW:".84",FROWN:".045",AGE:".12",TURN:".34",LIPS:"1.35",LIPC:"vec3(1.15,.5,.5)",HOOD:".62"},code:common+`
float wavy(vec3 p){ return .055*sin(p.y*6.+p.x*7.+2.*sin(p.z*3.))+.12*(fbm(vec3(p.x*13.+1.4*sin(p.y*5.),p.y*1.6,p.z*13.))-.5); }
vec2 map(vec3 w){ vec3 p=turned(w),q=vec3(abs(p.x),p.yz); vec2 r=vec2(face(p),1.); r=U(r,vec2(length(q-EYE)-.16,2.)); r=U(r,vec2(brow2(p,.026),12.));
  float hair=ell(p-vec3(0,.46,-.12),vec3(.82,.84,.96)); hair=smin(hair,cap(q,vec3(.68,.25,-.12),vec3(.86,-.75,.02),.24,.3),.2); hair=smin(hair,cap(q,vec3(.86,-.75,.02),vec3(1.02,-1.7,.25),.3,.24),.2); hair+=wavy(p); hair=smax(hair,-ell(p-vec3(.05,-.06,.7),vec3(.56,.7,.68)),.06); r=U(r,vec2(hair*.7,3.));
  r=U(r,vec2(torso(w,1.),1.)); float b=torso(w,1.)-.04; b=max(b,w.y+1.5+.12*sin(w.x*4.)); r=U(r,vec2(b,4.));
  float pe=1e3; for(int i=zero;i<9;i++){ float a=(float(i)-4.)*.3; pe=min(pe,length(w-vec3(.5*sin(a),-1.0-.17*cos(a)+.02,-.02+.52*cos(a)))-.078); } r=U(r,vec2(pe,13.));
  vec3 k=w-vec3(.9,-1.1,.85); k.xy*=rot(-.18); r=U(r,vec2(fist(k),1.)); float co=1e3; for(int i=zero;i<4;i++){ float x=-.225+.15*float(i); co=min(co,cap(k,vec3(x,.2,.17),vec3(x*1.5+.03*sin(float(i)*9.),.52+.07*sin(float(i)*5.),.2),.05,.018)); } co=min(co,box(k-vec3(0,.2,.17),vec3(.31,.05,.09),.04)); r=U(r,vec2(co+.02*(vn(k*24.)-.5),14.)); return r; }
vec4 material(float m,vec3 w,vec3 n,float g,float f){ vec3 p=turned(w); if(m<1.5) return skin(p,vec3(.36,.2,.13),g,f); if(m<2.5) return eyeball(p,vec3(.08,.55,.62),.12); if(m<3.5){ float s=fbm(vec3(p.x*13.+1.4*sin(p.y*5.),p.y*1.6,p.z*13.)); return vec4(mix(vec3(.01,.12,.2),vec3(.16,.62,.72),smoothstep(.38,.66,s))+vec3(.5,.62,.6)*pow(s,6.)*4.,.08); } if(m<4.5) return vec4(vec3(.02,.1,.17)*(.5+g),0.); if(m<12.5) return vec4(.02,.07,.1,0.); if(m<13.5) return vec4(.72,.68,.62,0.); return vec4(vec3(.75,.16,.09)*(.6+.8*g),0.); }
vec3 front(vec2 u){ vec2 v=u-vec2(-.72,-.78); float s=fbm(vec3(v*4.+3.,2.)),r=length(v*vec2(1.,1.1)); float ring=smoothstep(.13,.0,abs(r-.42-.16*(s-.5)))*smoothstep(.62,.2,s)*step(-.3,u.y*.4+.2-v.x*.3); return vec3(.35,.75,.82)*ring*.75+vec3(.7,.95,1.)*pow(max(s-.42,0.),2.)*5.*smoothstep(.62,.3,r); }`},
cinderheel:{seed:5.2,def:{...base,COLD:"vec3(.12,.1,.17)",WARM:"vec3(1.,.36,.05)",KEY:"vec3(1.,.82,.66)",JAW:".96",FROWN:".075",AGE:".35",TURN:"-.3",SMILE:"1.",OPEN:".55",LIPC:"vec3(1.1,.55,.5)"},code:common+`
float fire(vec3 p){ p.x+=.13*sin(p.y*5.2+p.z*2.)*smoothstep(.4,1.4,p.y); float d=ell(p-vec3(0,.46,-.12),vec3(.76,.76,.9)); for(int i=zero;i<7;i++){ float x=float(i)-3.,s=sin(x*7.3); d=smin(d,cap(p,vec3(x*.2,.75-.05*x*x*.6,-.1+.12*s),vec3(x*.31+.1*s,1.48-.075*x*x+.17*s,-.15+.2*s),.23,.012),.14); } return d+.09*(fbm(vec3(p.x*7.,p.y*3.,p.z*7.))-.5); }
vec2 map(vec3 w){ vec3 p=turned(w),q=vec3(abs(p.x),p.yz); vec2 r=vec2(face(p),1.); r=U(r,vec2(length(q-EYE)-.16,2.)); r=U(r,vec2(brow2(p,.036),12.)); r=U(r,vec2(ell(p-vec3(0,-.42,.55),vec3(.2,.12,.13)),9.));
  float hair=smax(fire(p),-crop(p,.0),.05); r=U(r,vec2(hair*.7,3.)); r=U(r,vec2(torso(w,1.1)+.04*(fbm(w*3.)-.5),4.));
  vec3 t=(w-vec3(0,-1.1,-.02)).xzy; t.z+=.12*t.x+.13*max(t.y,0.); float sc=torus(t*vec3(1.,1.15,.8),.52,.16)+.07*(fbm(vec3(t.xy*3.,t.z*9.))-.5); vec3 t2=t-vec3(.03,.02,.2); sc=min(sc,torus(t2*vec3(1.,1.1,.8),.44,.13)+.06*(fbm(vec3(t2.xy*3.,t2.z*11.))-.5)); vec3 en=w-vec3(.42,-1.55,.62); en.xy*=rot(.22); sc=min(sc,box(en+vec3(.05*sin(en.y*5.),0,.04*sin(en.x*22.)),vec3(.17,.48,.05),.04)); r=U(r,vec2(sc*.6,8.));
  vec3 k=w-vec3(-.95,-1.02,.85); k.xy*=rot(.15); r=U(r,vec2(fist(k),1.)); return r; }
vec4 material(float m,vec3 w,vec3 n,float g,float f){ vec3 p=turned(w); if(m<1.5){ vec4 c=skin(p,vec3(.6,.36,.24),g,f); float fr=smoothstep(.72,.8,vn(p*30.))*exp(-7.*dot(vec2(abs(p.x)-.3,p.y+.13),vec2(abs(p.x)-.3,p.y+.13)))*step(.3,p.z); c.rgb*=1.-.5*fr; return c; } if(m<2.5) return eyeball(p,vec3(.75,.3,.04),.15);
  if(m<3.5){ float s=fbm(vec3(p.x*7.,p.y*3.-1.,p.z*7.)); float t=s*1.2+.32*(1.25-p.y)*.8-.12; return vec4(mix(vec3(.75,.06,.01),mix(vec3(1.,.3,.03),vec3(1.,.75,.25),smoothstep(.5,.8,t)),smoothstep(.25,.6,t)),1.15+1.6*smoothstep(.45,.8,t)); }
  if(m<4.5) return vec4(vec3(.09,.05,.045)*(.5+g),0.); if(m<8.5) return vec4(vec3(.8,.45,.07)*(.45+.9*g),0.); if(m<9.5){ float l=smoothstep(.0,.012,abs(fract(p.x*13.)-.5)*.077); return vec4(vec3(.8,.74,.62)*(.35+.65*l)*(1.-.85*smoothstep(.006,.0,abs(p.y+.43-1.6*p.x*p.x))),.12); } return vec4(.22,.05,.015,0.); }
vec3 front(vec2 u){ float s=fbm(vec3(u.x*5.,u.y*3.,8.)); vec2 v=u-vec2(-.68,-.36); float fl=smoothstep(.28,.72,s+.35-1.25*length(v*vec2(1.5,.85)))*smoothstep(-.35,.05,v.y+.2*s); float em=sparks(u,4.)*(.6+.4*u.x); return vec3(1.,.42,.07)*(fl*1.1+em)+vec3(1.,.4,.08)*.3*exp(-4.*length(v)); }`},
bramblehorn:{seed:9.3,def:{...base,COLD:"vec3(.08,.25,.17)",WARM:"vec3(.85,.62,.16)",KEY:"vec3(.9,1.,.84)",JAW:"1.2",FROWN:".12",AGE:".9",TURN:".18"},code:common+`
vec2 map(vec3 w){ vec3 p=turned(w),q=vec3(abs(p.x),p.yz); vec2 r=vec2(face(p),1.); r=U(r,vec2(length(q-EYE)-.16,2.)); r=U(r,vec2(brow2(p,.052),3.));
  float hair=ell(p-vec3(0,.43,-.12),vec3(.78,.79,.92))+.11*(strands(p,8.)-.5); hair=smax(hair,-crop(p,.02),.05); r=U(r,vec2(hair*.8,3.));
  float an=cap(q,vec3(.34,.98,-.1),vec3(.74,1.22,-.15),.12,.09); an=min(an,cap(q,vec3(.74,1.22,-.15),vec3(1.1,1.5,-.05),.08,.03)); an=min(an,cap(q,vec3(.74,1.22,-.15),vec3(1.28,1.2,.05),.065,.02)); an=min(an,cap(q,vec3(.55,1.1,-.12),vec3(.6,1.6,.05),.06,.02)); an=min(an,cap(q,vec3(.98,1.43,-.1),vec3(.96,1.8,.1),.045,.015)); an+=.03*(fbm(q*vec3(9.))-.5); r=U(r,vec2(an*.8,12.));
  float be=ell(p-vec3(0,-.72,.32),vec3(.52,.56,.46)); be=smin(be,cap(q,vec3(.56,.0,.12),vec3(.45,-.6,.25),.09,.2),.15); vec3 z=p*7.; be+=.12*(abs(sin(z.x+2.*vn(z))*sin(z.y*1.2+z.x*.6))-.45)+.05*(vn(p*22.)-.5); be=smax(be,-ell(p-vec3(0,-.4,.82),vec3(.22,.1,.3)),.05); r=U(r,vec2(be*.55,11.));
  float b=torso(w,1.42); r=U(r,vec2(b,1.)); vec3 s=w; s.xy*=rot(-.62); r=U(r,vec2(max(b-.05,abs(s.x+.72)-.15)*.8,4.)); float mo=max(b-.06+.12*(fbm(w*6.)-.5),1.02-abs(w.x)-.35*(fbm(w*3.)-.5)); r=U(r,vec2(mo*.6,11.)); return r; }
vec4 material(float m,vec3 w,vec3 n,float g,float f){ vec3 p=turned(w); if(m<1.5) return skin(p,vec3(.42,.25,.15),g,f); if(m<2.5) return eyeball(p,vec3(.36,.62,.08),.2); if(m<3.5) return vec4(vec3(.07,.045,.02)*(.5+g),0.); if(m<4.5) return vec4(vec3(.13,.07,.035)*(.5+g),0.); if(m<11.5) return vec4(mix(vec3(.035,.1,.025),vec3(.22,.36,.06),smoothstep(.3,.75,g))*(.7+.7*f),0.); return vec4(mix(vec3(.15,.09,.045),vec3(.42,.3,.17),g),0.); }
vec3 front(vec2 u){ return vec3(.55,.75,.18)*sparks(u,3.)*.45; }`},
brassjaw:{seed:2.6,def:{...base,COLD:"vec3(.12,.2,.26)",WARM:"vec3(1.,.4,.08)",KEY:"vec3(.95,.95,1.)",TURN:".34"},code:common+`
vec2 map(vec3 w){ vec3 p=turned(w),q=vec3(abs(p.x),p.yz); float d=ell(p-vec3(0,.32,-.05),vec3(.74,.78,.82)); d=max(d,-p.y-.12); d=min(d,box(p-vec3(0,.3,.02),vec3(.03,.82,.86),.02)+0.*p.x); d=max(d,-ell(p-vec3(0,.1,.9),vec3(.62,.17,.42))); vec2 r=vec2(d,5.);
  float br=box(p-vec3(0,.31,.58),vec3(.66,.055,.28),.04); r=U(r,vec2(br,5.)); r=U(r,vec2(ell(p-vec3(0,.08,.1),vec3(.62,.3,.6)),10.));
  r=U(r,vec2(length(p-vec3(-.27,.09,.62))-.135,13.)); r=U(r,vec2(torus(p-vec3(-.27,.09,.68),.15,.035),5.)); r=U(r,vec2(length(p-vec3(.27,.09,.62))-.09,7.)); r=U(r,vec2(torus(p-vec3(.27,.09,.68),.12,.045),8.));
  float j=box(p-vec3(0,-.42,.2),vec3(.6-.22*clamp(-p.y-.3,0.,.6),.36,.55),.14); j=max(j,-box(p-vec3(0,-.42,.8),vec3(.36,.13,.2),.04)); r=U(r,vec2(j*.9,8.)); for(int i=zero;i<5;i++) r=U(r,vec2(cap(p,vec3(-.28+.14*float(i),-.58,.68),vec3(-.28+.14*float(i),-.26,.68),.028,.028),5.));
  float ri=1e3; for(int i=zero;i<5;i++){ ri=min(ri,length(q-vec3(.1+.115*float(i),.31,.86-.06*float(i)))-.026); } ri=min(ri,length(q-vec3(.47,-.2,.74))-.035); ri=min(ri,length(q-vec3(.42,-.65,.73))-.035); r=U(r,vec2(ri,5.));
  r=U(r,vec2(cap(q,vec3(.6,-.18,.1),vec3(.74,-.18,.1),.17,.15),5.)); vec3 c=p-vec3(.58,.92,-.2); r=U(r,vec2(max(length(c.xz)-.12+.02*step(.2,c.y),abs(c.y)-.32),8.));
  float n=length(w.xz-vec2(0,-.15))-.36-.045*sin(w.y*36.); n=max(n,abs(w.y+1.05)-.5); r=U(r,vec2(n*.7,10.)); float t=torso(w,1.15); r=U(r,vec2(t,8.)); vec3 s=vec3(abs(w.x)-1.12,w.y+1.42,w.z+.15); s.xy*=rot(-.5); float pd=ell(s,vec3(.62,.36,.62)); pd=min(pd,ell(s+vec3(-.12,.22,0),vec3(.62,.34,.66))); r=U(r,vec2(pd,5.)); vec3 pl=w-vec3(0,-1.62,.42); r=U(r,vec2(box(pl,vec3(.42,.34,.14),.08),5.)); r=U(r,vec2(torus(pl-vec3(0,0,.14),.17,.045),8.)); r=U(r,vec2(length(pl-vec3(0,0,.1))-.12,13.)); r=U(r,vec2(length(abs(pl)-vec3(.34,.26,.13))-.03,8.)); return r; }
vec4 material(float m,vec3 w,vec3 n,float g,float f){ float wear=smoothstep(.5,.72,g); if(m<5.5) return vec4(mix(vec3(.6,.36,.11),vec3(.12,.2,.15),wear*.65),0.); if(m<7.5) return vec4(1.,.17,.01,1.3); if(m<8.5) return vec4(mix(vec3(.3,.15,.055),vec3(.07,.09,.07),wear*.6)*1.1,0.); if(m<10.5) return vec4(.02,.016,.013,0.); return vec4(.05,.5,.62,1.1); }
vec3 front(vec2 u){ float s=fbm(vec3(u*vec2(3.,2.)+vec2(0,-1.),6.)); return vec3(.5,.52,.55)*pow(s,2.5)*1.3*smoothstep(.45,.05,abs(u.x-.42-.25*(u.y-.8)-.3*(s-.5)))*smoothstep(.62,1.,u.y+.15)+vec3(1.,.3,.05)*.3*exp(-11.*length(u-vec2(.29,.27))); }`},
thunderpalm:{seed:6.6,def:{...base,COLD:"vec3(.16,.15,.42)",WARM:"vec3(.85,.2,.3)",KEY:"vec3(.86,.9,1.1)",JAW:".88",FROWN:".075",AGE:"2.6",TURN:".26",LIPC:"vec3(1.,.66,.62)",HOOD:".6"},code:common+`
vec2 map(vec3 w){ vec3 p=turned(w),q=vec3(abs(p.x),p.yz); vec2 r=vec2(face(p)+.0*sin(p.y*40.+3.*sin(p.x*5.))*smoothstep(.4,.55,p.y)*smoothstep(.95,.7,p.y),1.); r=U(r,vec2(length(q-EYE)-.16,2.)); r=U(r,vec2(brow2(p,.036),3.));
  float hair=ell(p-vec3(0,.44,-.12),vec3(.73,.74,.88))+.05*(fbm(vec3(p.x*16.,p.y*4.,p.z*3.))-.5); hair=smax(hair,-crop(p,.07),.05); vec3 b=p-vec3(0,1.24,-.22); hair=min(hair,ell(b,vec3(.36,.3,.34))+.06*(fbm(vec3(b.x*4.,b.y*16.+4.*b.x,b.z*4.))-.5)); r=U(r,vec2(hair*.8,3.)); r=U(r,vec2(torus((p-vec3(0,1.09,-.22)).xzy,.24,.055),4.)); r=U(r,vec2(cap(p,vec3(-.55,1.5,-.1),vec3(.55,1.16,-.1),.028,.02),5.));
  r=U(r,vec2(torus(q-vec3(.72,-.27,.0),.09,.022),5.)); float t=torso(w,1.05); r=U(r,vec2(t,1.)); float ro=t-.06+.05*(fbm(w*vec3(5.,1.5,5.))-.5); ro=max(ro,((.36+.62*(w.y+1.25))-abs(w.x))*step(0.,w.z)); r=U(r,vec2(ro*.7,4.)); float ed=max(ro-.03,abs(abs(w.x)-(.42+.62*(w.y+1.25)))-.06); r=U(r,vec2(max(ed,-w.z)*.7,8.));
  vec3 k=w-vec3(-.86,-.92,.95); k.xy*=rot(.1); k.yz*=rot(-.12); r=U(r,vec2(palm(k/1.12)*1.12*.85,1.)); return r; }
vec4 material(float m,vec3 w,vec3 n,float g,float f){ vec3 p=turned(w); if(m<1.5) return skin(p,vec3(.5,.32,.21),g,f); if(m<2.5) return eyeball(p,vec3(.35,.4,1.),.3); if(m<3.5) return vec4(vec3(.6,.62,.68)*(.4+.9*g),0.); if(m<4.5) return vec4(vec3(.3,.03,.06)*(.4+1.1*g),0.); if(m<5.5) return vec4(.8,.5,.15,0.); return vec4(vec3(.62,.42,.13)*(.5+.9*g),0.); }
float zap(vec2 u,vec2 a,vec2 b,float s){ vec2 d=b-a; float l=length(d); d/=l; vec2 q=u-a; float x=dot(q,d),y=dot(q,vec2(-d.y,d.x)); y+=.2*(vn(vec3(x*7.,s,1.))-.5)*smoothstep(0.,.15,x)+.09*(vn(vec3(x*23.,s,4.))-.5); float w=step(0.,x)*step(x,l); return w*(.006/(abs(y)+.004)+.018/(abs(y)+.05))*(1.-.6*x/l); }
vec3 front(vec2 u){ vec2 a=vec2(-.58,-.3); float z=zap(u,a,vec2(-1.05,.75),1.)+zap(u,a,vec2(-.42,.95),5.)+zap(u,a,vec2(-1.1,-.05),9.)+zap(u,a,vec2(.05,-.62),13.)*.7+zap(u,vec2(.6,.95),vec2(1.05,.1),17.)*.7; return vec3(.62,.6,1.)*z*.75+vec3(.4,.4,1.)*.4*exp(-4.5*length(u-a)); }`},
duskveil:{seed:8.8,def:{...base,COLD:"vec3(.14,.12,.34)",WARM:"vec3(1.,.42,.2)",JAW:".86",FROWN:".07",AGE:".15",TURN:"-.26",HOOD:".7",BACK:"dusk"},code:`vec3 dusk(vec2 u);`+common+`
vec2 map(vec3 w){ vec3 p=turned(w),q=vec3(abs(p.x),p.yz); float f=face(p); vec2 r=vec2(f,1.); r=U(r,vec2(length(q-EYE)-.16,2.)); r=U(r,vec2(brow2(p,.034),3.));
  float ve=smin(ell(p-vec3(0,-.62,.24),vec3(.6,.98,.62)),cap(p,vec3(0,-.02,.86),vec3(0,-.2,.93),.07,.11),.28)-.01+.045*sin(p.x*15.+2.5*sin(p.y*2.6)+p.y*1.5)*smoothstep(-.12,-.95,p.y); ve=max(ve,p.y+.1+.16*q.x*q.x-.0); ve+=.0; ve=max(ve,-1.5-p.y); r=U(r,vec2(ve*.7,8.));
  float ch=max(abs(p.y+.1+.16*q.x*q.x)-.02,min(f-.05,smin(ell(p-vec3(0,-.62,.24),vec3(.6,.98,.62)),cap(p,vec3(0,-.02,.86),vec3(0,-.2,.93),.07,.11),.28)-.03)); r=U(r,vec2(ch*.8,5.)); float fo=.035*sin(p.x*7.+p.y*3.+3.*vn(p*2.))+.05*(fbm(p*3.)-.5); float ho=ell(p-vec3(0,.3,-.18),vec3(.98,1.08,1.02)); ho=smin(ho,cap(q,vec3(.6,-.3,-.2),vec3(.85,-1.6,-.1),.42,.6),.3)+fo; ho=smax(ho,-ell(p-vec3(0,.0,.78),vec3(.56,.76,.82)),.07); r=U(r,vec2(ho*.65,4.));
  float tr=abs(ell(p-vec3(0,.0,.78),vec3(.59,.79,.82)))-.03; tr=max(tr,abs(ho)-.05); r=U(r,vec2(tr*.6,5.)); vec3 g=p-vec3(0,.52,.7); r=U(r,vec2((abs(g.x)*1.3+abs(g.y)*.8+abs(g.z)-.1)*.55,14.)); r=U(r,vec2(max(abs(p.y-.52-.4*q.x*q.x)-.015,f-.05)*.8,5.)); r=U(r,vec2(torso(w,1.05)+fo,4.));
  vec3 k=w-vec3(.72,-1.14,.95); k.xy*=rot(.5); r=U(r,vec2(fist(k*1.1)/1.1,1.)); vec3 b=k-vec3(0,0,.12); b.xy=b.yx; float bl=max(abs(b.x+.0)-.13*(1.-smoothstep(.55,1.55,b.y)),0.); float blade=box(b-vec3(0,.95,0),vec3(.13*(1.-smoothstep(.6,1.62,b.y)),.7,.022),.01); r=U(r,vec2(blade*.6,6.)); r=U(r,vec2(box(b-vec3(0,.36,0),vec3(.24,.05,.07),.03),5.)); r=U(r,vec2(length(b-vec3(0,-.42,0))-.09,5.)); return r; }
vec4 material(float m,vec3 w,vec3 n,float g,float f){ vec3 p=turned(w); if(m<1.5) return skin(p,vec3(.38,.215,.13),g,f); if(m<2.5) return eyeball(p,vec3(.1,.7,.6),.25); if(m<3.5) return vec4(.02,.014,.012,0.); if(m<4.5) return vec4(vec3(.045,.06,.17)*(.5+1.1*g),0.); if(m<5.5) return vec4(.85,.52,.16,0.); if(m<6.5) return vec4(.75,.8,.88,.1); if(m<8.5) return vec4(vec3(.42,.06,.15)*(.5+.9*g),0.); return vec4(.05,.75,.62,1.4); }
vec3 dusk(vec2 u){ vec3 c=backdrop(u); vec2 v=u-vec2(-.62,.58); float r=length(v),k=length(v-vec2(.12,.06)); float mo=smoothstep(.31,.295,r)*smoothstep(.275,.31,k); return c+vec3(1.,.85,.6)*(mo*(1.1+.5*fbm(vec3(u*9.,1.)))+.1*exp(-3.*r)); }
vec3 front(vec2 u){ return vec3(0); }`}
};
