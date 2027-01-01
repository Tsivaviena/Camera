import test from 'node:test';
import assert from 'node:assert/strict';
import {
  INITIAL_SIM_STATE,
  SIM_FILTERS,
  SIM_MODES,
  computeNextModeState,
  computeSimCssFilter,
  computeSimVisualScale,
  formatShutterLabel,
  resolveSimLens,
} from './cameraSim';

test('108 MP mode locks to main sensor ID 0 at 1x and clears Macro', () => {
  const fromMacro = { ...INITIAL_SIM_STATE, activeLens: 'MACRO' as const, zoomRatio: 5.0 };
  const next = computeNextModeState(fromMacro, 'ULTRA_108MP');
  assert.equal(next.zoomRatio, 1.0);
  assert.equal(next.activeLens, 'MAIN');
  const lens = resolveSimLens(next);
  assert.equal(lens.cameraId, '0');
  assert.equal(lens.sessionType, 32775);
  assert.equal(lens.resolutionLabel, '12032×9024');
});

test('Portrait mode restricts strictly to 1x (ID 0) and 2x (ID 2)', () => {
  const from5x = { ...INITIAL_SIM_STATE, zoomRatio: 5.0, activeLens: 'TELE_5X' as const };
  const next = computeNextModeState(from5x, 'PORTRAIT');
  assert.equal(next.zoomRatio, 2.0);
  assert.equal(resolveSimLens(next).cameraId, '2');

  const at1x = { ...next, zoomRatio: 1.0, activeLens: 'MAIN' as const };
  assert.equal(resolveSimLens(at1x).cameraId, '0');
});

test('True optical divisors keep 5x further zoomed than 2x', () => {
  const tele2Max = resolveSimLens({ ...INITIAL_SIM_STATE, zoomRatio: 3.6, activeLens: 'TELE_2X' });
  const tele5At5 = resolveSimLens({ ...INITIAL_SIM_STATE, zoomRatio: 5.0, activeLens: 'TELE_5X' });
  assert.equal(tele2Max.cameraId, '2');
  assert.equal(tele5At5.cameraId, '5');
  assert.ok(tele5At5.equiv35mm > tele2Max.equiv35mm, `Expected 5x (${tele5At5.equiv35mm}) > 3.6x (${tele2Max.equiv35mm})`);
  assert.ok(Math.abs(tele5At5.cropFactor - 1.32) < 0.02);
});

test('Macro stays active across Photo/Pro/AI/Filters and resets on Video/Night', () => {
  const macroPhoto = { ...INITIAL_SIM_STATE, mode: 'PHOTO' as const, activeLens: 'MACRO' as const, zoomRatio: 1.0 };
  assert.equal(resolveSimLens(macroPhoto).cameraId, '4');
  assert.equal(computeNextModeState(macroPhoto, 'PRO').activeLens, 'MACRO');
  assert.equal(computeNextModeState(macroPhoto, 'VIDEO').activeLens, 'MAIN');
  assert.equal(computeNextModeState(macroPhoto, 'NIGHT').activeLens, 'MAIN');
});

test('All 8 camera modes and 8 filter presets are defined and format helpers work', () => {
  assert.equal(SIM_MODES.length, 8);
  assert.equal(SIM_FILTERS.length, 8);
  assert.equal(formatShutterLabel(8_333_333), '1/120s');
  assert.equal(formatShutterLabel(2_000_000_000), '2.0s');
  assert.ok(computeSimCssFilter({ ...INITIAL_SIM_STATE, mode: 'FILTERS', activeFilterId: 'mono' }).includes('grayscale(1)'));
  assert.ok(computeSimVisualScale(10, false, false) > computeSimVisualScale(5, false, false));
});
