import struct,sys
def leer(ruta):
    d=open(ruta,'rb').read()
    assert d[:4]==b'\x9b\xc1\x3a\xfe' and struct.unpack('>H',d[4:6])[0]==202
    ini=struct.unpack('>I',d[8:12])[0]
    words={}
    def ch(p):
        b=d[p]
        if b>=0x20: return b,p+1
        if b==0x1F: return None,p+1
        return int.from_bytes(d[p:p+3],'big'),p+3
    stack=[(ini,'')]
    while stack:
        p,pre=stack.pop()
        n=d[p];p+=1
        if n&0x80: n=((n&0x7F)<<8)|d[p];p+=1
        for _ in range(n):
            f=d[p];p+=1; s=''
            if f&0x20:
                while True:
                    c,p=ch(p)
                    if c is None: break
                    s+=chr(c)
            else:
                c,p=ch(p); s=chr(c)
            w=pre+s; freq=None
            if f&0x10: freq=d[p];p+=1
            t=f&0xC0
            if t:
                k=t>>6
                off=int.from_bytes(d[p:p+k],'big')
                if off: stack.append((p+off,w))
                p+=k
            if f&0x10 and f&0x08:
                p+=int.from_bytes(d[p:p+2],'big')
            if f&0x04:
                while True:
                    a=d[p];p+=1
                    p+=(a&0x30)>>4
                    if not a&0x80: break
            if freq is not None and not f&0x02: words[w]=freq
    return words
