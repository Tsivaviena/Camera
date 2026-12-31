import test from 'node:test';
import assert from 'node:assert/strict';
import {
  TUCANA_DEVICES,
  computeOpticalMetrics,
  resolveTucanaZoom,
  isValidAndroidPackageName,
  generatePrivAppXml,
  generateHiddenApiXml,
} from './tucanaOptics';

test('Tucana inventory contains 15 HAL devices and 6 standalone physical lenses', () => {
  assert.equal(TUCANA_DEVICES.length, 15);
  const standalone = TUCANA_DEVICES.filter((d) => d.logicalType === 0);
  assert.equal(standalone.length, 6);
  assert.equal(standalone.find((d) => d.id === '0')?.hasOis, true);
  assert.equal(standalone.find((d) => d.id === '5')?.hasOis, true);
});

test('Optical metrics match Tucana main and ultra-wide specifications', () => {
  const main = computeOpticalMetrics(TUCANA_DEVICES[0]);
  assert.ok(main.megapixels > 26.5 && main.megapixels < 27.5);
  assert.ok(main.equiv35mm > 22 && main.equiv35mm < 26);

  const uw = computeOpticalMetrics(TUCANA_DEVICES[3]);
  assert.ok(uw.dfovDeg > 105 && uw.dfovDeg < 112);

  const tele5x = computeOpticalMetrics(TUCANA_DEVICES[5]);
  assert.ok(tele5x.dfovDeg > 24 && tele5x.dfovDeg < 29);
});

test('Public zoom resolver switches sensors at exact Tucana thresholds', () => {
  assert.equal(resolveTucanaZoom(0.6, false).cameraId, '3');
  assert.equal(resolveTucanaZoom(0.95, false).cameraId, '3');
  assert.equal(resolveTucanaZoom(1.0, false).cameraId, '0');
  assert.equal(resolveTucanaZoom(1.9, false).cameraId, '0');
  assert.equal(resolveTucanaZoom(2.0, false).cameraId, '2');
  assert.equal(resolveTucanaZoom(3.6, false).cameraId, '2');
  assert.equal(resolveTucanaZoom(3.7, false).cameraId, '5');
  assert.equal(resolveTucanaZoom(10.0, false).cameraId, '5');
  // Clamps to 10x in public mode
  assert.equal(resolveTucanaZoom(30.0, false).requestedRatio, 10.0);
});

test('SAT zoom resolver uses device 6 for photo, device 8 for video, up to 50x', () => {
  const photo = resolveTucanaZoom(25.0, true, false);
  assert.equal(photo.cameraId, '6');
  assert.equal(photo.usingSat, true);
  assert.equal(photo.requestedRatio, 25.0);

  const video = resolveTucanaZoom(60.0, true, true);
  assert.equal(video.cameraId, '8');
  assert.equal(video.requestedRatio, 50.0);
});

test('Package name validation and Magisk XML generation work accurately', () => {
  assert.equal(isValidAndroidPackageName('com.tucana.camera'), true);
  assert.equal(isValidAndroidPackageName('Invalid'), false);
  assert.equal(isValidAndroidPackageName('com..bad'), false);

  const privXml = generatePrivAppXml('com.example.mycam');
  assert.ok(privXml.includes('package="com.example.mycam"'));
  assert.ok(privXml.includes('android.permission.SYSTEM_CAMERA'));
  assert.equal((privXml.match(/<permission name=/g) ?? []).length, 18);

  const hiddenXml = generateHiddenApiXml('com.example.mycam');
  assert.ok(hiddenXml.includes('hidden-api-whitelisted-app package="com.example.mycam"'));
});
