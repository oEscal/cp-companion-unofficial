#!/usr/bin/env python3
"""Build offline APK notices from reviewed POM metadata and actual runtime artifacts."""
import argparse
from collections import defaultdict
import io
import json
import os
from pathlib import Path
import re
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / 'app/build/generated/third-party-notices/assets/third-party-notices.txt'
MAVEN_CENTRAL = 'https://repo.maven.apache.org/maven2/'
CENTRAL_MIRROR = 'https://maven-central.storage-download.googleapis.com/maven2/'


def indexed_notices(data: bytes, metadata: bytes) -> list[tuple[str, str]]:
    """Split Play services bundles only when the index accounts for every byte."""
    try:
        index = json.loads(metadata)
        parts = []
        cursor = 0
        for component, span in sorted(index.items(), key=lambda item: item[1]['start']):
            start = span['start']
            end = start + span['length']
            if not start < end <= len(data) or data[cursor:start] != f'\n\n{component}:\n\n'.encode():
                return []
            parts.append((component, data[start:end].decode('utf-8')))
            cursor = end
        return parts if cursor == len(data) else []
    except (AttributeError, KeyError, TypeError, ValueError):
        return []  # Keep the entire document if an upstream format changes.


def embedded_notices(data: bytes, prefix: str = ''):
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        for name in sorted(archive.namelist()):
            if name.endswith(('/', '.class')): continue
            if name == 'third_party_licenses.txt' and 'third_party_licenses.json' in archive.NameToInfo:
                # The generator groups identical texts while retaining every artifact and component.
                parts = indexed_notices(archive.read(name), archive.read('third_party_licenses.json'))
                if parts:
                    for component, text in parts:
                        yield prefix + name + ' / ' + component, text
                    continue
            if any(word in name.lower() for word in ('license', 'notice', 'copyright')):
                yield prefix + name, archive.read(name).decode('utf-8').strip()
            elif name == 'classes.jar' or (name.startswith('libs/') and name.endswith('.jar')):
                yield from embedded_notices(archive.read(name), prefix + name + '!')


def module_key(coordinate: str) -> str:
    parts = coordinate.rsplit(':', 2)
    if len(parts) != 3:
        raise ValueError(f'Invalid Maven coordinate: {coordinate}')
    return ':'.join(parts[:2])


def coordinate_parts(coordinate: str) -> tuple[str, str, str]:
    parts = coordinate.rsplit(':', 2)
    if len(parts) != 3:
        raise ValueError(f'Invalid Maven coordinate: {coordinate}')
    return parts[0], parts[1], parts[2]


def license_key(license_item: dict[str, str]) -> str:
    url = license_item.get('url', '').strip()
    if url:
        # Treat HTTP and HTTPS links to the same license document as equivalent.
        from urllib.parse import urlsplit
        parsed = urlsplit(url)
        return f"url:{parsed.netloc.lower()}{parsed.path.rstrip('/')}"
    return 'name:' + re.sub(r'\s+', ' ', license_item.get('name', '')).strip().casefold()


def pom_licenses(data: bytes) -> list[dict[str, str]]:
    root = ET.fromstring(data)

    def children(parent, name):
        return [child for child in list(parent) if child.tag.rsplit('}', 1)[-1] == name]

    def child_text(parent, name):
        values = children(parent, name)
        return values[0].text.strip() if values and values[0].text else ''

    result = []
    for licenses_node in children(root, 'licenses'):
        for item in children(licenses_node, 'license'):
            name = child_text(item, 'name')
            url = child_text(item, 'url')
            if name or url:
                result.append({'name': name or url, 'url': url})
    return result


def _read_pom(url: str) -> list[dict[str, str]]:
    request = urllib.request.Request(url, headers={'User-Agent': 'CP-Companion-notice-generator'})
    with urllib.request.urlopen(request, timeout=15) as response:
        return pom_licenses(response.read())


def fetch_pom(url: str) -> list[dict[str, str]]:
    # Follow the Gradle fallback while retaining canonical URLs in the notices.
    if os.environ.get('CP_USE_CENTRAL_MIRROR') == 'true' and url.startswith(MAVEN_CENTRAL):
        try:
            return _read_pom(CENTRAL_MIRROR + url.removeprefix(MAVEN_CENTRAL))
        except urllib.error.URLError:
            pass
    return _read_pom(url)


def versioned_pom_url(entry: dict, coordinate: str) -> str:
    old_version = coordinate_parts(entry['coordinate'])[2]
    new_version = coordinate_parts(coordinate)[2]
    url = entry['pom']
    if old_version == new_version:
        return url

    updated = url.replace(f'/{old_version}/', f'/{new_version}/')
    updated = updated.replace(f'-{old_version}.pom', f'-{new_version}.pom')
    if updated == url:
        raise ValueError(f"Cannot construct the updated POM URL for {coordinate} from {url}")
    return updated


def new_module_pom(coordinate: str) -> tuple[str, list[dict[str, str]]]:
    group, artifact, version = coordinate_parts(coordinate)
    artifact_path = f"{group.replace('.', '/')}/{artifact}/{version}/{artifact}-{version}.pom"
    bases = (
        ['https://dl.google.com/dl/android/maven2/', MAVEN_CENTRAL]
        if group.startswith('androidx.')
        else [MAVEN_CENTRAL, 'https://dl.google.com/dl/android/maven2/']
    )
    failures = []
    for base in bases:
        url = base + artifact_path
        try:
            return url, fetch_pom(url)
        except (urllib.error.URLError, ET.ParseError) as exc:
            failures.append(f'{url}: {exc}')
    raise ValueError(f'Could not read the published POM for {coordinate}: ' + '; '.join(failures))


def reviewed_metadata(coordinate: str, entry: dict, approved_license_keys: set[str]) -> tuple[list[dict[str, str]], str, str | None]:
    old_version = coordinate_parts(entry['coordinate'])[2]
    new_version = coordinate_parts(coordinate)[2]
    pom_url = versioned_pom_url(entry, coordinate)

    if old_version == new_version:
        return entry['licenses'], pom_url, entry.get('licenseSource')

    try:
        current_licenses = fetch_pom(pom_url)
    except (urllib.error.URLError, ET.ParseError) as exc:
        raise ValueError(f'Could not verify the license metadata for {coordinate} at {pom_url}: {exc}') from exc

    license_source = entry.get('licenseSource')
    if not current_licenses and license_source:
        try:
            current_licenses = fetch_pom(license_source)
        except (urllib.error.URLError, ET.ParseError) as exc:
            raise ValueError(f'Could not verify inherited license metadata for {coordinate} at {license_source}: {exc}') from exc

    if not current_licenses:
        raise ValueError(f'No license metadata found for updated dependency {coordinate}; review its POM and update docs/third-party/dependencies.json.')

    reviewed = {license_key(item) for item in entry['licenses']}
    published = {license_key(item) for item in current_licenses}
    if published != reviewed:
        raise ValueError(
            f'License metadata changed for {coordinate}. Reviewed licenses: {entry["licenses"]}; '
            f'published POM licenses: {current_licenses}. Review docs/third-party/dependencies.json.'
        )
    if not published.issubset(approved_license_keys):
        raise ValueError(f'Unapproved license metadata for {coordinate}; review docs/third-party/dependencies.json.')
    return current_licenses, pom_url, license_source


def unreviewed_module_metadata(coordinate: str, approved_license_keys: set[str]) -> tuple[list[dict[str, str]], str]:
    try:
        pom_url, licenses = new_module_pom(coordinate)
    except (urllib.error.URLError, ET.ParseError) as exc:
        raise ValueError(f'Could not verify the license metadata for new dependency {coordinate}: {exc}') from exc
    if not licenses:
        raise ValueError(f'No license metadata found for new dependency {coordinate} at {pom_url}; review its license before merging.')

    unapproved = [item for item in licenses if license_key(item) not in approved_license_keys]
    if unapproved:
        raise ValueError(
            f'New dependency {coordinate} declares license(s) not yet approved: {unapproved}. '
            'Review the license and add it to docs/third-party/dependencies.json.'
        )
    return licenses, pom_url


def generate(dependencies: Path | None = None) -> str:
    metadata = json.loads((ROOT / 'docs/third-party/dependencies.json').read_text())
    reviewed = {module_key(entry['coordinate']): entry for entry in metadata}
    approved_license_keys = {
        license_key(item)
        for entry in metadata
        for item in entry['licenses']
    }
    artifacts = defaultdict(list)
    for line in (dependencies or ROOT / 'app/build/reports/release-dependencies.tsv').read_text().splitlines():
        coordinate, filename = line.split('\t', 1)
        if coordinate.startswith('cp-companion:'):
            continue  # This project's shared library is covered by the project license.
        artifacts[coordinate].append(Path(filename))
    sections = ['CP Companion — third-party software notices\n\nCopyright and license rights remain with the upstream authors.\nThis inventory covers the resolved release runtime, including transitive libraries.\nDependency metadata and embedded notices follow.']
    embedded = defaultdict(set)
    for coordinate in sorted(artifacts):
        key = module_key(coordinate)
        entry = reviewed.get(key)
        if entry:
            licenses, pom_url, license_source = reviewed_metadata(coordinate, entry, approved_license_keys)
        else:
            licenses, pom_url = unreviewed_module_metadata(coordinate, approved_license_keys)
            license_source = None
        if not licenses:
            raise ValueError(f'No reviewed license: {coordinate}')
        rendered_licenses = '\n'.join(
            item['name'] + (f" — {item['url']}" if item.get('url') else '')
            for item in licenses
        )
        sections.append(coordinate + '\n' + rendered_licenses + '\nMetadata: ' + pom_url + ('\nInherited license: ' + license_source if license_source else ''))
        for path in artifacts[coordinate]:
            for name, text in embedded_notices(path.read_bytes()):
                embedded[text].add(coordinate + ' / ' + name)
    for text, sources in sorted(embedded.items(), key=lambda pair: sorted(pair[1])):
        sections.append('Embedded notice for:\n' + '\n'.join(sorted(sources)) + '\n\n' + text)
    for name in ('Apache-2.0.txt', 'MPL-2.0.txt'):
        sections.append(name + '\n\n' + (ROOT / 'docs/third-party' / name).read_text().strip())
    sections.append('OkHttp Android bundles Public Suffix List data in assets/PublicSuffixDatabase.list under MPL-2.0.\nSource: https://publicsuffix.org/list/public_suffix_list.dat\nThe MPL-2.0 text is included above. CP Companion does not modify that data.')
    return '\n\n'.join(sections) + '\n'


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--output', type=Path, default=OUTPUT)
    parser.add_argument('--dependencies', type=Path, help='Resolved runtime report for the phone or watch module')
    args = parser.parse_args()
    result = generate(args.dependencies)
    if args.check:
        if not args.output.exists() or args.output.read_text() != result:
            raise SystemExit('Generated third-party notices are stale. Rebuild the app to regenerate them.')
        print('Third-party notices match every resolved release dependency.')
    else:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(result)
        print(f'Wrote {args.output}')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
