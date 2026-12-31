"""A stand-in for Modrinth, and jars with a loader's metadata."""
import hashlib
import io
import json
import urllib.error
import urllib.parse
import zipfile


def jar(mod='', loader='fabric', needs='', inside=()) -> bytes:
    data = io.BytesIO()
    with zipfile.ZipFile(data, 'w') as archive:
        names = [f'META-INF/jars/{n}.jar' for n, _ in enumerate(inside)]
        for name, content in zip(names, inside):
            archive.writestr(name, content)
        if loader == 'fabric' and mod:
            archive.writestr('fabric.mod.json', json.dumps({'id': mod, 'jars': [{'file': name} for name in names],
                                                            'depends': {'fabricloader': needs} if needs else {}}))
        elif mod:
            archive.writestr('META-INF/neoforge.mods.toml', f'[[mods]]\nmodId="{mod}"\n' + (
                f'[[dependencies.{mod}]]\nmodId="neoforge"\ntype="required"\nversionRange="{needs}"\n' if needs else ''))
            archive.writestr('META-INF/jarjar/metadata.json', json.dumps({'jars': [{'path': name} for name in names]}))
    return data.getvalue()


class FakeModrinth:
    """`read` answers like read_url."""

    def __init__(self):
        self.projects, self.versions, self.files, self.asked = {}, {}, {}, []
        self.offline = False

    def add(self, slug, number, needs=(), kind='release', mc='1.20.4', loader='fabric', content=None, name=None):
        """`needs`: slugs, slug@number for one version, or a file name that isn't on Modrinth."""
        self.projects.setdefault(slug, {'id': f'P{slug}', 'slug': slug})
        content = jar(slug, loader) if content is None else content
        url = f'https://cdn.modrinth.com/data/{slug}/{number}/{slug}.jar'
        self.files[url] = content
        self.versions[f'V{slug}{number}'] = {
            'id': f'V{slug}{number}', 'project_id': f'P{slug}', 'version_number': number, 'version_type': kind,
            'date_published': f'2026-01-{len(self.versions) + 1:02}T00:00:00Z', 'loaders': [loader], 'game_versions': [mc],
            'files': [{'primary': True, 'filename': name or f'{slug}-{number}.jar', 'url': url,
                       'hashes': {'sha512': hashlib.sha512(content).hexdigest()}}],
            'dependencies': [self._need(need) for need in needs]}

    @staticmethod
    def _need(need):
        if need.endswith('.jar'):
            return {'dependency_type': 'required', 'project_id': None, 'version_id': None, 'file_name': need}
        optional, _, need = need.rpartition('?')
        slug, _, number = need.partition('@')
        return {'dependency_type': 'optional' if optional else 'required', 'project_id': None if number else f'P{slug}',
                'version_id': f'V{slug}{number}' if number else None, 'file_name': None}

    def read(self, url, cancel):
        self.asked.append(url)
        if self.offline:
            raise urllib.error.URLError('no network')
        if url in self.files:
            return self.files[url]
        if 'fabricmc' in url:
            return json.dumps([{'version': v} for v in ('0.20.1', '0.20.0-beta', '0.19.3', '0.18.6')]).encode()
        if 'neoforged' in url:
            return json.dumps({'versions': ['21.1.200', '21.1.250', '21.1.269', '21.5.1-beta']}).encode()
        parts = urllib.parse.urlsplit(url)
        kind, name, *more = urllib.parse.unquote(parts.path).removeprefix('/v2/').split('/')
        if kind == 'version':
            found = self.versions.get(name)
        else:
            found = next((p for p in self.projects.values() if name in (p['id'], p['slug'])), None)
            if found and more:
                asked = urllib.parse.parse_qs(parts.query)
                loaders, games = json.loads(asked['loaders'][0]), json.loads(asked['game_versions'][0])
                found = [v for v in self.versions.values() if v['project_id'] == found['id'] and set(loaders) & set(v['loaders'])
                         and set(games) & set(v['game_versions'])]
        if found is None:
            raise FileNotFoundError(url)
        return json.dumps(found).encode()
