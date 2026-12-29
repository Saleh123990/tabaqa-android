# test parts: a T with overhangs, lying on its side; a tiny OBJ cube in a 3MF with two objects
import zipfile, struct, sys
def box(x0,y0,z0,x1,y1,z1):
    v=[(x,y,z) for z in(z0,z1) for y in(y0,y1) for x in(x0,x1)]
    return v,[(0,2,3),(0,3,1),(4,5,7),(4,7,6),(0,1,5),(0,5,4),(2,6,7),(2,7,3),(0,4,6),(0,6,2),(1,3,7),(1,7,5)]
def stl(p,boxes):
    t=[tuple(v[i] for i in f) for v,fs in boxes for f in fs]
    open(p,'wb').write(b'\0'*80+struct.pack('<I',len(t))+b''.join(struct.pack('<12fH',0,0,0,*[c for q in f for c in q],0) for f in t))
D='/tmp/tabaqa-models/'; import os; os.makedirs(D,exist_ok=True)
# one closed outline, extruded: a T whose arms hang in the air
o=[(-4,0),(4,0),(4,30),(20,30),(20,36),(-20,36),(-20,30),(-4,30)]; tri=[(0,1,2),(0,2,7),(6,7,5),(7,2,5),(2,3,4),(2,4,5)]
v=[(x,y,z) for y in(-8,8) for x,z in o]; f=[(a,b,c) for a,b,c in tri]+[(a+8,c+8,b+8) for a,b,c in tri]+[q for i in range(8) for j in[(i+1)%8] for q in((i,i+8,j+8),(i,j+8,j))]
stl(D+'tee.stl',[(v,f)])
m=lambda i,b:f'<object id="{i}" type="model" name="part{i}"><mesh><vertices>'+''.join('<vertex x="%g" y="%g" z="%g"/>'%q for q in b[0])+'</vertices><triangles>'+''.join('<triangle v1="%d" v2="%d" v3="%d"/>'%q for q in b[1])+'</triangles></mesh></object>'
with zipfile.ZipFile(D+'two.3mf','w') as z:
    z.writestr('[Content_Types].xml','<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/></Types>')
    z.writestr('_rels/.rels','<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Target="/3D/3dmodel.model" Id="rel0" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>')
    z.writestr('3D/3dmodel.model','<?xml version="1.0" encoding="UTF-8"?><model unit="millimeter" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02"><resources>'+m(1,box(0,0,0,20,20,10))+m(2,box(0,0,0,15,30,25))+'</resources><build><item objectid="1"/><item objectid="2" transform="1 0 0 0 1 0 0 0 1 40 0 0"/></build></model>')
open(D+'bad.stl','w').write('this is not a model')
