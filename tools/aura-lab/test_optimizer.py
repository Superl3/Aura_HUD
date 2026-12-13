import optimizer as o
import unittest,tempfile,json
from pathlib import Path
class Test(unittest.TestCase):
    def setUp(self):
        t=tempfile.TemporaryDirectory();self.addCleanup(t.cleanup);self.p=Path(t.name)/'app.json';self.d={}
    def write(self,op,k):
        if op=='reset':self.d.pop(k,None)
        else:self.d[k]='true'
    def apply(self,v,fn=None):return o.change(self.d.copy,fn or self.write,self.p,v)
    def test_roundtrip(self):
        for v in o.FACTORS.values():
            self.apply(v);self.assertEqual(self.d,{o.INV:'true',v:'true'})
        self.apply(None);self.assertEqual(self.d,{})
    def test_rollback(self):
        self.apply('DOWNSCALE_80')
        def fail(op,k):
            if k=='DOWNSCALE_50':raise ValueError('rejected')
            self.write(op,k)
        self.assertRaises(RuntimeError,self.apply,'DOWNSCALE_50',fail)
        self.assertEqual(self.d,{o.INV:'true','DOWNSCALE_80':'true'})
    def test_foreign(self):
        self.d[o.INV]='false'
        self.assertRaises(ValueError,self.apply,None);self.assertEqual(self.d[o.INV],'false')
    def test_dump(self):
        dump='\n'.join('ChangeId(1; name='+k+('; packageOverrides={a.b=true, a.bc=false}' if k==o.INV else '')+')' for k in o.ALL)
        self.assertEqual(o.parse(dump,'a.b'),{o.INV:'true'})
        self.assertEqual(o.parse(dump,'a.bc'),{o.INV:'false'})
        self.assertEqual(o.parse(dump,'a.bcd'),{})
        self.assertRaises(ValueError,o.parse,'denied','a.b')
    def test_interrupted(self):
        def fail(op,k):
            self.write(op,k)
            raise KeyboardInterrupt
        self.assertRaises(KeyboardInterrupt,self.apply,'DOWNSCALE_75',fail)
        self.apply(None);self.assertFalse(self.d)
if __name__=='__main__':unittest.main()
