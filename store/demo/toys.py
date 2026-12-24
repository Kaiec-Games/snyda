"""Draws the frames of the toy film for the store screenshots: a car pushes in, blocks stack up.
Run: Blender -b -P toys.py -- <out folder> [frames]"""
import bpy, math, random, sys
out, *only = sys.argv[sys.argv.index('--') + 1:]
random.seed(4)
bpy.ops.wm.read_factory_settings(use_empty=True)
sc = bpy.context.scene
sc.render.engine = next(e for e in ('BLENDER_EEVEE_NEXT', 'BLENDER_EEVEE') if e in {i.identifier for i in bpy.types.RenderSettings.bl_rna.properties['engine'].enum_items} or e == 'BLENDER_EEVEE')
sc.render.resolution_x, sc.render.resolution_y = 1080, 1920
sc.eevee.taa_render_samples = 32
sc.view_settings.view_transform = 'Standard'
w = bpy.data.worlds.new('w'); sc.world = w; w.use_nodes = True
w.node_tree.nodes['Background'].inputs[0].default_value = (.75, .85, 1, 1); w.node_tree.nodes['Background'].inputs[1].default_value = .55
def mat(name, c, rough=.45):
    m = bpy.data.materials.new(name); m.use_nodes = True; b = m.node_tree.nodes['Principled BSDF']
    b.inputs['Base Color'].default_value = (*c, 1); b.inputs['Roughness'].default_value = rough; return m
RED, YEL, BLU, GRN, PNK = [mat(n, c) for n, c in dict(r=(.8, .05, .06), y=(1, .6, .03), b=(.03, .25, .8), g=(.12, .55, .12), p=(.9, .15, .4)).items()]
TABLE, WALL, DARK, WHITE = mat('t', (.55, .33, .17), .6), mat('w', (.2, .55, .62), .9), mat('d', (.02, .02, .03)), mat('h', (.9, .9, .9))
def solid(o, m, bevel=.05):
    o.data.materials.append(m); b = o.modifiers.new('b', 'BEVEL'); b.width = bevel; b.segments = 4
    for p in o.data.polygons: p.use_smooth = True
    return o
def box(size, loc, m, bevel=.05):
    bpy.ops.mesh.primitive_cube_add(size=1, location=loc); o = bpy.context.object; o.scale = size
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True); return solid(o, m, bevel)
def cyl(r, d, loc, m, rot=(0, 0, 0), top=None):
    if top is None: bpy.ops.mesh.primitive_cylinder_add(radius=r, depth=d, location=loc, rotation=rot, vertices=48)
    else: bpy.ops.mesh.primitive_cone_add(radius1=r, radius2=top, depth=d, location=loc, rotation=rot, vertices=48)
    return solid(bpy.context.object, m, .03)
box((14, 9, .2), (0, 0, -.1), TABLE, .01); box((16, .2, 14), (0, 3.6, 5), WALL, .01)
# the tower: each piece appears at its frame
tower = [(3, box((1, 1, 1), (-.62, 0, .5), RED)), (4, box((1, 1, 1), (.62, 0, .5), BLU)), (5, box((2.5, .95, .45), (0, 0, 1.23), YEL)),
         (6, box((1, 1, 1), (0, 0, 1.96), GRN)), (7, cyl(.45, .9, (0, 0, 2.91), PNK)), (8, cyl(.68, .85, (0, 0, 3.79), RED, top=.04))]
for i, (_, o) in enumerate(tower): o.rotation_euler.z = random.uniform(-.12, .12) if i not in (2,) else .03
# the car
root = bpy.data.objects.new('car', None); sc.collection.objects.link(root)
parts = [box((1.7, .85, .42), (0, 0, .45), YEL, .12), box((.9, .75, .42), (-.1, 0, .82), WHITE, .12)]
parts += [cyl(.26, .2, (x, y, .26), DARK, (math.pi / 2, 0, 0)) for x in (-.52, .52) for y in (-.42, .42)]
for p in parts: p.parent = root
root.location.y = -1.75
def light(kind, loc, energy, size=None, rot=(0, 0, 0)):
    d = bpy.data.lights.new('l', kind); d.energy = energy
    if size: d.size = size
    o = bpy.data.objects.new('l', d); o.location = loc; o.rotation_euler = rot; sc.collection.objects.link(o)
light('AREA', (-4, -5, 7), 650, 3, (math.radians(45), 0, math.radians(-38))); light('AREA', (5, -4, 4), 160, 4, (math.radians(55), 0, math.radians(52)))
cam = bpy.data.objects.new('cam', bpy.data.cameras.new('cam')); sc.collection.objects.link(cam); sc.camera = cam
cam.location = (0, -11.5, 3.6); cam.rotation_euler = (math.radians(82), 0, 0); cam.data.lens = 50; cam.data.sensor_fit = 'VERTICAL'; cam.data.sensor_height = 36
N = 12
for f in ([int(x) for x in only] or range(1, N + 1)):
    for at, o in tower: o.hide_render = f < at
    # small jitters, as if moved by hand
    root.location.x = -3.4 + f * .52 + random.uniform(-.04, .04); root.rotation_euler.z = random.uniform(-.07, .07)
    sc.render.image_settings.file_format = 'JPEG'; sc.render.image_settings.quality = 90
    sc.render.filepath = f'{out}/toys{f:02d}.jpg'; bpy.ops.render.render(write_still=True)
