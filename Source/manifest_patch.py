"""Minimal binary AndroidManifest patch: append strings; insert only permission and receiver.
Pinned input APK hashes in patch.py guard the exact binary layout. No resource IDs changed."""
import struct
P=lambda fmt,*v:struct.pack('<'+fmt,*v)
U=lambda fmt,d,o=0:struct.unpack_from('<'+fmt,d,o)

PERMISSION='android.permission.REQUEST_INSTALL_PACKAGES'
RECEIVER='com.betterstremio.tv.ApkInstallReceiver'
ANDROID='http://schemas.android.com/apk/res/android'
NONE=0xffffffff

def chunks(d):
    assert U('HHI',d)==(3,8,len(d))
    p=8
    while p<len(d):
        t,h,n=U('HHI',d,p)
        assert n>=h>=8 and p+n<=len(d)
        yield t,d[p:p+n]
        p+=n
    assert p==len(d)

def pool_strings(c):
    typ,h,n,count,styles,flags,start,style_start=U('HH6I',c)
    assert typ==1 and h==28 and not styles and not flags and not style_start
    strings=[]
    for i in range(count):
        off=start+U('I',c,h+4*i)[0]
        ln=U('H',c,off)[0];assert ln<0x8000
        strings.append(c[off+2:off+2+ln*2].decode('utf-16le'))
    return strings

def encode_pool(strings):
    offsets=[];b=bytearray()
    for s in strings:
        offsets.append(len(b));raw=s.encode('utf-16le');assert len(raw)//2<0x8000
        b+=P('H',len(raw)//2)+raw+b'\x00\x00'
    while len(b)%4:b.append(0)
    start=28+4*len(strings)
    return P('HH6I',1,28,start+len(b),len(strings),0,0,start,0)+b''.join(P('I',x) for x in offsets)+b

def patch_manifest(d):
    parts=list(chunks(d));strings=pool_strings(parts[0][1])
    assert PERMISSION not in strings and RECEIVER not in strings
    strings.extend([PERMISSION,RECEIVER])
    ix=lambda x:strings.index(x)
    def attr(name,value,boolean=False):
        v=int(value) if boolean else ix(value)
        return P('IIIHBBI',ix(ANDROID),ix(name),NONE if boolean else v,8,0,0x12 if boolean else 3,v)
    def element(name,attrs):
        start=P('HHIIIIIHHHHHH',0x102,16,36+20*len(attrs),1,NONE,NONE,ix(name),20,20,len(attrs),0,0,0)
        end=P('HHIIIII',0x103,16,24,1,NONE,NONE,ix(name))
        return start+b''.join(attrs)+end
    out=[encode_pool(strings)]
    perm_added=recv_added=False
    for t,c in parts[1:]:
        if t==0x102 and strings[U('I',c,20)[0]]=='application':
            assert not perm_added
            out.append(element('uses-permission',[attr('name',PERMISSION)]));perm_added=True
            out.append(c)
            out.append(element('receiver',[attr('name',RECEIVER),attr('exported',False,True)]));recv_added=True
        else:out.append(c)
    assert perm_added and recv_added
    b=b''.join(out)
    return P('HHI',3,8,8+len(b))+b

if __name__=='__main__':
    import sys, pathlib
    pathlib.Path(sys.argv[2]).write_bytes(patch_manifest(pathlib.Path(sys.argv[1]).read_bytes()))
