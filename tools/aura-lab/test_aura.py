import unittest,tempfile,cv2 as c,numpy as np
from pathlib import Path
import aura
from unittest.mock import patch
class Test(unittest.TestCase):
    def test_target(self):
        with patch('aura.adb',return_value='abc device device:psq') as fn:
            self.assertRaises(RuntimeError,aura.target,None)
            self.assertEqual(fn.call_count,1)
        with patch('aura.adb',side_effect=['xyz device device:axrpuck','axrpuck']):
            self.assertEqual(aura.target(None),'xyz')
    def test_diff(self):
        with tempfile.TemporaryDirectory() as t:
            p=Path(t)
            for k in 'idle record after live view end'.split():
                aura.save(p/(k+'.json'),{'cpm':['X',k] if k in ('record','view') else []})
            aura.compare(p)
            self.assertIn('COMMON candidates\ncpm | X',(p/'diff.txt').read_text())
    def test_crop(self):
        with tempfile.TemporaryDirectory() as t:
            im=c.cvtColor(aura.board(),c.COLOR_GRAY2BGR)
            test=c.resize(im[90:990,160:1760],(1920,1080))
            data=aura.measure(im,test,Path(t))
            self.assertAlmostEqual(data['area_ratio'],25/36,places=2)
            self.assertRaises(ValueError,aura.measure,im,np.zeros_like(im),Path(t))
if __name__=='__main__':unittest.main()
