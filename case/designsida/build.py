import trimesh,numpy as np,base64,json,glob,os,zlib
H=os.path.dirname(os.path.abspath(__file__));C=os.path.dirname(H)+'/';os.chdir(H);U=C+'out_mindre/';D={}
fs={os.path.basename(f)[:-4]:f for f in glob.glob(U+'knapp_*.stl')};
for n in('lock_utskrift','underdel','skyddsram_palimmad'):fs[n]=C+'out_mindre_fin/'+n+'.stl'
R=C+'out_mindre_fin/'
fs['provbit_usb']=R+'provbit_usb.stl'
for n in('xiao','usb','modul'):fs['vy_'+n]=R+'vy/'+n+'.stl'
fs['kretskort_3d']=C+'out_mindre/kretskort_3d.stl'
for n,f in fs.items():
    m=trimesh.load(f);v=m.vertices;lo=v.min(0);sc=(v.max(0)-lo).max()/65535
    q=np.round((v-lo)/sc).astype('<u2');i=m.faces.astype('<u2');assert len(v)<65536,n
    D[n]=dict(lo=lo.round(4).tolist(),sc=float(sc),v=base64.b64encode(q.tobytes()).decode(),i=base64.b64encode(i.tobytes()).decode())
open('index.html','w').write(open('mall.html').read().replace('/*DATA*/','var D='+json.dumps(D)+';'))
print(os.path.getsize('index.html'))
