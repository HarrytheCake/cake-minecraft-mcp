"""Run with: uv run --project ../server --extra test python -m pytest -p no:cacheprovider"""
import io
import struct
import zipfile
from pathlib import Path

import pytest

import names_check as nc
import yarn_names as yn

NAMES = Path(__file__).parent.parent / 'agent/src/main/resources/names'


def class_file(name, parent='java/lang/Object', interfaces=(), fields=(), methods=()):
    """The bytes of a class with these members, each a pair of name and descriptor."""
    pool = []

    def add(entry):
        if entry not in pool:
            pool.append(entry)
        return pool.index(entry) + 1

    def utf(text):
        return add(b'\x01' + struct.pack('>H', len(text.encode())) + text.encode())

    def cls(text):
        return add(b'\x07' + struct.pack('>H', utf(text)))

    add(b'\x03' + struct.pack('>i', 7))
    body = struct.pack('>HHHH', 0x21, cls(name), cls(parent), len(interfaces)) + b''.join(struct.pack('>H', cls(i)) for i in interfaces)
    for members in (fields, methods):
        body += struct.pack('>H', len(members))
        for member, descriptor in members:  # with one attribute, which must be skipped
            body += struct.pack('>HHHH', 1, utf(member), utf(descriptor), 1) + struct.pack('>HI', utf('Extra'), 3) + b'abc'
    return struct.pack('>IHHH', 0xCAFEBABE, 0, 52, len(pool) + 1) + b''.join(pool) + body + b'\0\0'


def jar(*classes):
    data = io.BytesIO()
    with zipfile.ZipFile(data, 'w') as z:
        z.writestr('assets/readme.txt', 'no class')
        for args in classes:
            z.writestr(args[0] + '.class', class_file(*args))
    return data.getvalue()


OBFUSCATED = jar(('a', 'java/lang/Object', ('c',), (('a', 'I'), ('b', 'Lb;')), (('a', '(Lb;)La;'), ('a', '()V'))),
                 ('b', 'a', (), (('a', 'J'),), ()), ('c', 'java/lang/Object', (), (), (('a', '()I'),)))
PLAIN = {
    'net.game.A': nc.Class('java.lang.Object', ('net.game.C',), {'count': 'int', 'child': 'net.game.B$In'},
                           [('find', ('net.game.B$In',), 'net.game.A'), ('run', (), 'void')]),
    'net.game.B$In': nc.Class('net.game.A', (), {'time': 'long'}, []),
    'net.game.C': nc.Class('java.lang.Object', (), {}, [('size', (), 'int')]),
}


def test_a_jar_with_plain_names():
    game = nc.from_jar(jar(('net/game/A', 'java/lang/Object', ('net/game/C',), (('list', '[[Lnet/game/C;'), ('on', 'Z')),
                            (('find', '(I[JLnet/game/C;)Ljava/util/List;'),))))
    assert game == {'net.game.A': nc.Class('java.lang.Object', ('net.game.C',), {'list': 'net.game.C[][]', 'on': 'boolean'},
                                          [('find', ('int', 'long[]', 'net.game.C'), 'java.util.List')])}


def test_mojangs_mappings():
    mappings = '''# (c) nobody
net.game.A -> a:
    int count -> a
    net.game.B$In child -> b
    12:13:net.game.A find(net.game.B$In) -> a
    void run() -> a
net.game.B$In -> b:
    long time -> a
net.game.C -> c:
    1:1:int size() -> a
'''
    assert nc.from_mojang(OBFUSCATED, mappings) == PLAIN


def test_mcp_names():
    srg = '''PK: . net/minecraft/src
CL: a net/game/A
CL: b net/game/B$In
CL: c net/game/C
FD: a/a net/game/A/field_1_a
FD: a/b net/game/A/field_2_b
FD: b/a net/game/B$In/field_3_c
MD: a/a (Lb;)La; net/game/A/func_1_a (Lnet/game/B$In;)Lnet/game/A;
MD: a/a ()V net/game/A/func_2_a ()V
MD: c/a ()I net/game/C/func_3_a ()I
'''
    names = {'field_1_a': 'count', 'field_2_b': 'child', 'field_3_c': 'time', 'func_1_a': 'find', 'func_2_a': 'run', 'func_3_a': 'size'}
    assert nc.from_mcp(OBFUSCATED, srg, names) == PLAIN


GAME = PLAIN | {
    'net.Client': nc.Class('java.lang.Object', (), {'at': 'net.game.B$In', 'screen': 'net.Screen'},
                           [('open', ('net.Screen',), 'void'), ('open', (), 'void'), ('execute', ('java.lang.Runnable',), 'void')]),
    'net.Screen': nc.Class('java.lang.Object', (), {}, []),
    'net.Title': nc.Class('net.Screen', (), {}, []),
    'net.Pics': nc.Class('java.lang.Object', (), {}, [('grab', ('java.io.File', 'java.lang.String', 'net.Screen', 'java.util.function.Consumer'), 'void')]),
}
FILE = {'client.class': 'net.Client', 'client.screen': 'screen', 'client.run': 'execute', 'client.level': 'at.count', 'client.set_screen': 'open',
        'screen.class': 'net.Title', 'client.world_screens': 'net.Screen,net.Title', 'screenshot.class': 'net.Pics', 'screenshot.method': 'grab',
        'screenshot.args': 'folder,name,target,callback', 'screenshot.target': 'screen'}


def test_everything_fits():
    assert nc.check(FILE, GAME) == {}


@pytest.mark.parametrize('key, value, why', [
    ('client.screen', 'screeen', 'net.Client has no screeen'),
    ('client.level', 'at.size()', None),  # from an interface of a parent
    ('client.level', 'at.count.more', "can't look into int"),
    ('client.level', 'at.run', 'net.game.B$In has no run'),  # a method, not a field
    ('client.run', 'open', 'net.Client has no open(java.lang.Runnable)'),
    ('client.set_screen', 'at.find', 'net.game.B$In has no find(net.Title)'),
    ('client.world_screens', 'net.Screen,net.Other', 'there is no net.Other'),
    ('screen.class', 'net.Nothing', 'there is no net.Nothing'),
    ('screenshot.args', 'folder,name,target', 'net.Pics has no grab(java.io.File, java.lang.String, net.Screen)'),
])
def test_what_does_not_fit(key, value, why):
    found = nc.check(FILE | {key: value}, GAME)
    assert found.get(key if key != 'screenshot.args' else 'screenshot.method') == why, found


def test_a_list_that_is_no_widget_needs_its_own_area():
    names = FILE | {'widget.class': 'net.game.A', 'list.class': 'net.game.B$In'}
    assert nc.check(names, GAME) == {}
    names['list.class'] = 'net.Screen'
    assert 'list.left' in nc.check(names, GAME)
    assert nc.check(names | {'list.left': 'x0'}, GAME) == {'list.left': 'net.Screen has no x0'}


def test_a_missing_class_is_told_once():
    found = nc.check(FILE | {'client.class': 'net.Gone'}, GAME)
    assert list(found) == ['client.class']


def test_an_unknown_key_is_an_error():
    with pytest.raises(SystemExit, match='client.new_thing'):
        nc.check(FILE | {'client.new_thing': 'a'}, GAME)


def test_a_names_file_is_read_like_java_does(tmp_path):
    file = tmp_path / 'a.properties'
    file.write_text('# a comment\na.b=c\\\n\t,d\n\n x.y = z() \n', encoding='utf-8')
    assert nc.read_names(file) == {'a.b': 'c,d', 'x.y': 'z()'}


def test_every_key_of_every_file_is_known():
    files = list(NAMES.glob('*.properties'))
    assert len(files) >= 5
    for file in files:
        nc.check(nc.read_names(file), {})


def test_a_list_can_name_a_package():
    game = GAME | {'net.game.realms.gui.Main': nc.Class('java.lang.Object', (), {}, [])}
    assert 'client.join_screens' not in nc.check(FILE | {'client.join_screens': 'net.game.realms.'}, game)
    assert nc.check(FILE | {'client.join_screens': 'net.game.realm.'}, game)['client.join_screens'] == 'there is no class in net.game.realm.'


def test_a_screen_nobody_listed_is_found():
    game = {name: nc.Class('java.lang.Object', (), {}, []) for name in (
        'com.mojang.realmsclient.gui.RealmsNewScreen', 'net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen', 'net.minecraft.client.gui.screens.multiplayer.ServerSelectionList',
        'net.minecraft.client.gui.screens.friends.FriendsOverlayScreen', 'net.minecraft.client.gui.screens.worldselection.EditWorldScreen', 'net.minecraft.client.gui.screens.OptionsScreen')}
    names = {'client.join_screens': 'com.mojang.realmsclient.,net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen', 'client.world_screens': 'a.B'}
    assert nc.unguarded(names, game) == ['net.minecraft.client.gui.screens.friends.FriendsOverlayScreen', 'net.minecraft.client.gui.screens.worldselection.EditWorldScreen']
    assert 'friends.FriendsOverlayScreen' in nc.check(names, game)['screens to refuse']
    assert nc.unguarded({}, {}) == []


def test_the_list_of_releases_must_match_what_fits():
    listed = {'1.20.2': '1.20.1', '1.20.6': '1.21.1'}
    assert nc.wrong_in_list('1.20.2', ['1.20.1'], listed) is None
    assert nc.wrong_in_list('1.20.1', ['1.20.1', '1.20.4'], listed) is None  # has a file of its own
    assert nc.wrong_in_list('1.21', ['1.21.1', '1.20.4'], listed) == 'fits the file of 1.21.1, but releases.properties has no line for it'
    assert nc.wrong_in_list('1.20.6', [], listed) == "releases.properties says 1.21.1, which doesn't fit"
    assert nc.wrong_in_list('1.16.5', [], listed) is None


def test_every_listed_release_has_a_file():
    listed = nc.read_names(nc.RELEASES)
    assert listed['1.12'] == '1.12.2' and listed['26.2'] == '26.4.1'
    assert {(NAMES / f'{of}-{nc.names_of(release)}.properties').is_file() for release, of in listed.items()} == {True}


def test_which_releases():
    versions = [{'id': i, 'type': t} for i, t in (('26.4.1', 'release'), ('26w10a', 'snapshot'), ('1.21.11', 'release'), ('1.14.4', 'release'), ('1.14.3', 'release'),
                                                   ('1.12.1', 'release'), ('1.12', 'release'), ('1.11.2', 'release'))]
    assert [v['id'] for v in nc.releases(versions)] == ['1.12', '1.12.1', '1.14.3', '1.14.4', '1.21.11', '26.4.1']


def test_the_names_file_can_say_what_a_call_takes():
    game = {'net.Client': nc.Class('java.lang.Object', (), {'player': 'net.Player', 'screen': 'net.Screen'}, [('load', ('net.Screen', 'java.lang.String'), 'void')]),
            'net.Player': nc.Class('java.lang.Object', (), {}, [('signed', ('java.lang.String', 'net.Text'), 'void')]),
            'net.Screen': nc.Class('java.lang.Object', (), {}, []), 'net.Text': nc.Class('java.lang.Object', (), {}, [])}
    names = {'client.class': 'net.Client', 'client.connection': 'player', 'client.screen': 'screen', 'client.open_world': 'load', 'client.open_world_args': 'screen,name',
             'connection.command': 'signed', 'connection.command_args': 'line,null'}
    assert nc.check(names, game) == {}
    assert nc.check(names | {'client.open_world_args': 'name'}, game) == {'client.open_world': 'net.Client has no load(java.lang.String)'}
    del names['connection.command_args']
    assert nc.check(names, game) == {'connection.command': 'net.Player has no signed(java.lang.String)'}


def test_what_only_1_12_needs():
    client, size, entity, item, place = 'net.minecraft.client.Minecraft', 'net.game.Size', 'net.game.Entity', 'net.minecraft.item.Item', 'net.minecraft.util.ResourceLocation'
    game = {client: nc.Class('java.lang.Object', (), {}, []),
            size: nc.Class('java.lang.Object', (), {}, [('width', (), 'int')]),
            entity: nc.Class('java.lang.Object', (), {'yaw': 'float', 'pitch': 'int'}, []),
            item: nc.Class('java.lang.Object', (), {}, []),
            'net.game.Slot': nc.Class('java.lang.Object', (), {'item': item}, []),
            place: nc.Class('java.lang.Object', (), {}, [('toString', (), 'java.lang.String')])}
    names = {'client.class': client, 'client.gui_class': size, 'client.gui_width': 'width()', 'client.gui_height': 'height()',  # asked at another object
             'player.class': entity, 'player.set_yaw': 'yaw', 'player.set_pitch': 'pitch',  # a field to set, the second of another type
             'slot.class': 'net.game.Slot', 'slot.item': 'item.getRegistryName().toString()'}  # a method that Forge adds
    assert nc.check(names, game) == {'client.gui_height': 'net.game.Size has no height()', 'player.set_pitch': 'net.game.Entity has no pitch(float)'}


def test_yarns_names_reach_the_classes_below():
    """`a.a(Lb;)La;` gets its name in a; the same method in b, below it, has no line of its own."""
    game = jar(('a', 'java/lang/Object', (), (('a', 'I'),), (('a', '(Lb;)La;'),)), ('b', 'a', (), (), (('a', '(Lb;)La;'), ('x', '()V'))))
    tiny = 'tiny\t2\t0\tofficial\tintermediary\tnamed\nc\ta\tnet/class_1\tnet/game/Thing\n\tf\tI\ta\tfield_1\tamount\n\tm\t(Lb;)La;\ta\tmethod_1\tlookUp\n\t\tp\t1\t\t\tkey\nc\tb\tnet/class_2\tnet/game/Small\n'
    found = nc.from_jar(game, *nc.yarn_names(game, tiny))
    assert found == {'net.game.Thing': nc.Class('java.lang.Object', (), {'amount': 'int'}, [('lookUp', ('net.game.Small',), 'net.game.Thing')]),
                     'net.game.Small': nc.Class('net.game.Thing', (), {}, [('lookUp', ('net.game.Small',), 'net.game.Thing'), ('x', (), 'void')])}


MAPPINGS = '''net.game.A -> a:
    int count -> a
    net.game.B$In child -> b
    net.game.A find(net.game.B$In) -> a
    void run() -> a
net.game.B$In -> b:
    long time -> a
net.game.C -> c:
    int size() -> a
'''
YARN = {'a': 'net/yarn/Thing', 'b': 'net/yarn/Small', 'c': 'net/yarn/Sized'}
YARN_MEMBERS = {('a', 'a'): 'amount', ('a', 'b'): 'inner', ('b', 'a'): 'moment', ('a', 'a', '(Lb;)La;'): 'lookUp', ('a', 'a', '()V'): 'go', ('c', 'a', '()I'): 'length'}


def translator(names):
    return yn.Translator(names, yn.Both(PLAIN, *yn.obfuscated(MAPPINGS), YARN, YARN_MEMBERS))


def test_a_file_with_yarns_names():
    names = {'client.class': 'net.game.A', 'client.level': 'child.count', 'client.tick': 'child.time', 'client.gui_width': 'child.size()', 'client.world_screens': 'net.game.C,net.game.A',
             'connection.command_prefix': '/', 'client.connection': 'child', 'level.class': 'net.game.B$In', 'pos.class': 'net.game.B$In', 'level.block': 'find'}
    t = translator(names)
    yarn = {key: t.value(key) for key in names}
    assert yarn == {'client.class': 'net.yarn.Thing', 'client.level': 'inner.amount', 'client.tick': 'inner.moment', 'client.gui_width': 'inner.length()',
                    'client.world_screens': '\\\n\tnet.yarn.Sized,\\\n\tnet.yarn.Thing', 'connection.command_prefix': '/', 'client.connection': 'inner', 'level.class': 'net.yarn.Small',
                    'pos.class': 'net.yarn.Small', 'level.block': 'lookUp'}


def test_a_name_that_yarn_lacks_is_an_error():
    t = translator({'client.class': 'net.game.A', 'client.level': 'count'})
    del t.both.yarn_members['a', 'a']
    try:
        with pytest.raises(nc.Missing, match='Yarn has no name'):
            t.value('client.level')
    finally:
        t.both.yarn_members['a', 'a'] = 'amount'


def test_screens_to_refuse_are_known_by_their_yarn_names():
    assert nc.unguarded({'client.join_screens': 'a.One'}, {}, ['a.One', 'a.Two']) == ['a.Two']


def test_only_the_way_onto_a_server_is_a_whole_package():
    """Yarn has the list of servers in the package of the screens that a server shows."""
    game = {name: nc.Class('java.lang.Object', (), {}, []) for name in ('m.List', 'm.Conduct')}
    t = yn.Translator({}, yn.Both(game, {'m.List': 'a', 'm.Conduct': 'b'}, {}, {'a': 'net/minecraft/client/gui/screen/multiplayer/List', 'b': 'net/minecraft/client/gui/screen/multiplayer/Conduct'}, {}))
    t.names = {'client.join_screens': 'm.List,m.Conduct', 'client.server_screens': 'm.Conduct'}
    assert t.value('client.join_screens') == '\\\n\tnet.minecraft.client.gui.screen.multiplayer.'
    assert t.value('client.server_screens') == '\\\n\tnet.minecraft.client.gui.screen.multiplayer.Conduct'
    names = {'client.server_screens': 'm.'}
    assert 'whole package' in nc.check(names, game)['client.server_screens']


def test_which_releases_have_yarn():
    assert [v for v in ('1.15.2', '1.16', '1.20.4', '1.21.11', '26.1') if nc.has_yarn(v)] == ['1.16', '1.20.4', '1.21.11']
