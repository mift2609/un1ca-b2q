#!/usr/bin/env python3
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
"""Acquire Spatial Core with a request-local S26U/EUX Galaxy Store profile.

Does not contact a phone or change Galaxy Store/account/system properties.
Uses the ODS request shape already used by module_utils.sh. Requires requests.
"""
import argparse
import hashlib
import json
from pathlib import Path
import time
from urllib.parse import urlsplit, urlunsplit
import xml.etree.ElementTree as ET
import zipfile

import requests

PACKAGE = 'com.samsung.android.spatialaiprovider'
PROFILE = dict(deviceId='SM-S948B', mcc='262', mnc='01', csc='EUX',
               sdkVer='37', oneUiVersion='90500')


def acquire(destination, metadata_only=False):
    destination.mkdir(parents=True, exist_ok=True)
    session = requests.Session()
    query = dict(PROFILE, appId=PACKAGE, versionCode='0', systemId=str(int(time.time())))
    response = session.get('https://vas.samsungapps.com/stub/stubUpdateCheck.as',
                           params=query, timeout=(15, 45))
    response.raise_for_status()
    update = ET.fromstring(response.content)
    product = update.findtext('productId', '')
    version = update.findtext('versionCode', '')
    name = update.findtext('versionName', '')
    if not product.isdigit() or not version.isdigit():
        raise RuntimeError('No catalog product: ' + update.findtext('resultMsg', 'unknown'))
    protocol = ET.Element('SamsungProtocol', networkType='0', openApiVersion='37',
                          deviceModel=PROFILE['deviceId'], mcc=PROFILE['mcc'],
                          mnc=PROFILE['mnc'], csc=PROFILE['csc'], version='7.7',
                          systemId=query['systemId'], deviceFeature=
                          'locale=en_GB||abi32=armeabi-v7a:armeabi||abi64=arm64-v8a||oneUiVersion=90500')
    request = ET.SubElement(protocol, 'request', id='2303', numParam='2')
    ET.SubElement(request, 'param', name='stduk').text = '0'
    ET.SubElement(request, 'param', name='productID').text = product
    response = session.post('https://uk-odc.samsungapps.com/ods.as',
                            data=ET.tostring(protocol, encoding='utf-8', xml_declaration=True),
                            headers={'Content-Type': 'text/plain'}, timeout=(15, 45))
    response.raise_for_status()
    values = {item.get('name'): item.text for item in ET.fromstring(response.content).iter('value')}
    uri = urlsplit(values.get('downLoadURI') or '')
    if uri.scheme not in ('http', 'https') or not (uri.hostname or '').endswith('.samsungapps.com'):
        raise RuntimeError('ODS returned no supported Samsung download URL')
    uri = urlunsplit(uri._replace(scheme='https'))
    expected = int(values.get('contentsSize') or '0')
    if expected <= 0:
        raise RuntimeError('ODS returned no positive content size')
    metadata = dict(package=PACKAGE, versionCode=version, versionName=name,
                    productId=product, bytes=expected, profile=PROFILE)
    print(json.dumps(metadata, indent=2), flush=True)
    if metadata_only:
        return
    target = destination / f'SpatialCore-{version}.apk'
    partial = destination / f'SpatialCore-{version}.apk.partial'
    record = destination / f'SpatialCore-{version}.json'
    if target.exists() or partial.exists() or record.exists():
        raise FileExistsError('Output already exists; use a new destination. No files overwritten.')
    digest = hashlib.sha256()
    size = 0
    # Failed downloads remain .partial for review and are never promoted to APKs.
    with session.get(uri, stream=True, timeout=(15, 60)) as response:
        response.raise_for_status()
        with partial.open('xb') as stream:
            for chunk in response.iter_content(1024 * 1024):
                size += len(chunk)
                if size > expected:
                    raise RuntimeError('Download exceeds catalog size')
                stream.write(chunk)
                digest.update(chunk)
    if size != expected:
        raise RuntimeError('Download size differs from catalog')
    with zipfile.ZipFile(partial) as archive:
        if 'AndroidManifest.xml' not in archive.namelist() or archive.testzip():
            raise RuntimeError('Invalid APK archive')
    # Exclusive creation prevents replacing an existing final artifact.
    target.hardlink_to(partial)
    partial.unlink()
    metadata['sha256'] = digest.hexdigest()
    metadata['signatureVerification'] = 'not-performed-by-downloader; run apksigner verify'
    with record.open('x') as stream:
        json.dump(metadata, stream, indent=2)
    print(target)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--metadata-only', action='store_true')
    args = parser.parse_args()
    acquire(args.output, args.metadata_only)
