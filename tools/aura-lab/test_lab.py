import tempfile
import unittest
from pathlib import Path
from unittest.mock import MagicMock, patch

import aura
import lab


class Runs(unittest.TestCase):
    def setUp(self):
        t = tempfile.TemporaryDirectory()
        self.addCleanup(t.cleanup)
        self.root = Path(t.name)
        self.dev = MagicMock()
        self.dev.apps.return_value = ['lab.demo']
        self.dev.shell.side_effect = lambda *cmd: 'Thermal Status: 0' if 'thermalservice' in cmd else 'Status: ok'
        self.dev.read.return_value = {}
        self.dev.apply.side_effect = lambda p, v: {lab.INV:'true', v:'true'} if v else {}

    def run_scale(self):
        lab.sweep(self.dev,self.root,'lab.demo',['1.25×','1.33×'],0)

    @patch('lab.collect')
    def test_complete(self, collect):
        self.run_scale()
        self.assertEqual([c.args[2] for c in collect.call_args_list],
                         ['baseline','scale-1.25','scale-1.33','restored'])
        self.dev.apply.assert_called_with('lab.demo',None)

    @patch('lab.collect', side_effect=[{}, KeyboardInterrupt()])
    def test_interrupt(self, collect):
        with self.assertRaises(KeyboardInterrupt):
            self.run_scale()
        self.dev.apply.assert_called_with('lab.demo',None)

    def test_hot(self):
        self.dev.shell.side_effect=None
        self.dev.shell.return_value='Thermal Status: 3'
        with self.assertRaises(RuntimeError):
            self.run_scale()
        self.dev.apply.assert_not_called()

    def test_external_settings(self):
        self.dev.read.return_value={lab.INV:'true'}
        with self.assertRaises(ValueError):
            self.run_scale()
        self.dev.apply.assert_not_called()

    def test_parallel(self):
        def shell(*args):
            if 'cpm' in args:
                raise TimeoutError()
            if 'display' in args:
                return 'Permission Denial'
            return 'Thermal Status: 1\nlevel: 52'
        d=aura.snapshot(shell,lab.EXTRA)
        self.assertEqual(len(d),16)
        self.assertTrue(d['cpm'][0].startswith('ERROR'))
        self.assertTrue(d['display'][0].startswith('UNAVAILABLE'))
        self.assertEqual(lab.metrics(d)[:2],['1','52'])

    def test_windows(self):
        data='Window #1 Window{1 u0 lab.demo/Main}:\n Requested w=1600 h=900 mGlobalScale=0.8\nWindow #2 Window{2 u0 lab.demo.other/Main}:\n Requested w=42 h=42'
        self.assertEqual(list(lab.window_rows(data,'lab.demo')),[('lab.demo/Main','1600','900','0.8')])

    @patch('aura.frame',return_value=None)
    @patch('aura.measure',side_effect=[ValueError('bad'),dict(width_ratio=.75,height_ratio=.8,area_ratio=.6,median_px=1)])
    def test_media_partial(self,*mocks):
        lab.media(self.root,'ref',['test'],[1,2])
        self.assertIn('0.6000',(self.root/'REPORT.md').read_text(encoding='utf8'))


if __name__=='__main__':
    unittest.main()
