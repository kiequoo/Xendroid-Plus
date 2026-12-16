package xendroid.compose.ui.x360

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

/** The avatar's file reading, animation and skinning, on a one-triangle figure built in the test. */
class X360AvatarTest {
    /**
     * A figure with two joints: "root" at the origin and "arm" one up from it. One triangle hangs on the
     * arm: (0,1,0), (1,1,0), (0,2,0) in the bind pose. A clip, "spin", turns the arm a quarter turn about Z
     * over a second; another, "Hello there!", lifts the root by one.
     */
    private fun glb(): ByteArray {
        val bin = ByteArrayOutputStream()
        val views = StringBuilder()
        fun add(bytes: ByteArray): Int {
            while (bin.size() % 4 != 0) bin.write(0)
            val at = bin.size()
            bin.write(bytes)
            if (views.isNotEmpty()) views.append(',')
            views.append("""{"buffer":0,"byteOffset":$at,"byteLength":${bytes.size}}""")
            return views.count { it == '{' } - 1
        }
        fun floats(vararg v: Float): ByteArray =
            ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> v.forEach { b.putFloat(it) } }.array()
        val q = (Math.PI / 4).toFloat()
        val position = add(floats(0f, 1f, 0f, 1f, 1f, 0f, 0f, 2f, 0f))
        val joints = add(byteArrayOf(1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0))
        val weights = add(floats(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f))
        val indices = add(ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN).putShort(0).putShort(1).putShort(2).array())
        val ibm = add(floats(
            1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f,
            1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, -1f, 0f, 1f,
        ))
        val times = add(floats(0f, 1f))
        val spin = add(floats(0f, 0f, 0f, 1f, 0f, 0f, sin(q), cos(q)))
        val liftTimes = add(floats(0f, 1f))
        val lift = add(floats(0f, 0f, 0f, 0f, 1f, 0f))
        val json = """
        {"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0,2]}],
         "nodes":[{"name":"root","children":[1]},{"name":"arm","translation":[0,1,0]},{"name":"body","mesh":0,"skin":0}],
         "skins":[{"joints":[0,1],"inverseBindMatrices":5}],
         "meshes":[{"primitives":[{"attributes":{"POSITION":0,"JOINTS_0":1,"WEIGHTS_0":2},"indices":3,"material":0}]}],
         "materials":[{"doubleSided":true,"alphaMode":"MASK","alphaCutoff":0.25}],
         "animations":[
           {"name":"spin","samplers":[{"input":6,"output":7,"interpolation":"LINEAR"}],"channels":[{"sampler":0,"target":{"node":1,"path":"rotation"}}]},
           {"name":"Hello there!","samplers":[{"input":8,"output":9}],"channels":[{"sampler":0,"target":{"node":0,"path":"translation"}}]}],
         "accessors":[
           {"bufferView":$position,"componentType":5126,"count":3,"type":"VEC3"},
           {"bufferView":$joints,"componentType":5121,"count":3,"type":"VEC4"},
           {"bufferView":$weights,"componentType":5126,"count":3,"type":"VEC4"},
           {"bufferView":$indices,"componentType":5123,"count":3,"type":"SCALAR"},
           {"bufferView":$position,"componentType":5126,"count":3,"type":"VEC3"},
           {"bufferView":$ibm,"componentType":5126,"count":2,"type":"MAT4"},
           {"bufferView":$times,"componentType":5126,"count":2,"type":"SCALAR"},
           {"bufferView":$spin,"componentType":5126,"count":2,"type":"VEC4"},
           {"bufferView":$liftTimes,"componentType":5126,"count":2,"type":"SCALAR"},
           {"bufferView":$lift,"componentType":5126,"count":2,"type":"VEC3"}],
         "bufferViews":[$views],"buffers":[{"byteLength":${bin.size()}}]}
        """.trimIndent()
        val jsonBytes = json.toByteArray().let { it + ByteArray((4 - it.size % 4) % 4) { ' '.code.toByte() } }
        val binBytes = bin.toByteArray().let { it + ByteArray((4 - it.size % 4) % 4) }
        val out = ByteBuffer.allocate(12 + 8 + jsonBytes.size + 8 + binBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67).putInt(2).putInt(out.capacity())
        out.putInt(jsonBytes.size).putInt(0x4E4F534A).put(jsonBytes)
        out.putInt(binBytes.size).putInt(0x004E4942).put(binBytes)
        return out.array()
    }

    private fun assertNear(expected: Float, actual: Float, what: String) =
        assertEquals(what, expected, actual, 1e-4f)

    @Test
    fun readsTheNodesMeshAndClips() {
        val m = AvatarGlb.parse(glb())
        assertEquals(3, m.nodes.size)
        assertEquals(0, m.nodes[1].parent)
        assertEquals(1, m.skins.size)
        assertEquals(1, m.vertexSets.size)
        assertEquals(1, m.primitives.size)
        assertEquals(AvatarAlpha.MASK, m.primitives[0].alpha)
        assertEquals(0.25f, m.primitives[0].cutoff, 0f)
        assertTrue(m.primitives[0].doubleSided)
        assertEquals(listOf("spin", "Hello there!"), m.clips.map { it.name })
        assertEquals(1f, m.clips[0].duration, 0f)
        assertEquals(1, m.clipNamed("hello"))
        assertEquals(-1, m.clipNamed("standing"))
        // Parents come before their children.
        assertTrue(m.order.indexOf(0) < m.order.indexOf(1))
    }

    @Test
    fun theRestPoseIsTheBindPose() {
        val rig = AvatarRig(AvatarGlb.parse(glb()))
        val p = rig.positions[0]
        val want = floatArrayOf(0f, 1f, 0f, 1f, 1f, 0f, 0f, 2f, 0f)
        for (i in want.indices) assertNear(want[i], p[i], "rest $i")
    }

    @Test
    fun aJointTurnsTheVerticesHungOnIt() {
        val m = AvatarGlb.parse(glb())
        val rig = AvatarRig(m)
        // A quarter turn about Z at the arm's own origin (0,1,0): (1,1,0) goes to (0,2,0), (0,2,0) to (-1,1,0).
        rig.rest(); rig.apply(m.clips[0], 1f); rig.update()
        val p = rig.positions[0]
        assertNear(0f, p[0], "v0 x"); assertNear(1f, p[1], "v0 y")
        assertNear(0f, p[3], "v1 x"); assertNear(2f, p[4], "v1 y")
        assertNear(-1f, p[6], "v2 x"); assertNear(1f, p[7], "v2 y")
        // Halfway through, an eighth of a turn.
        rig.rest(); rig.apply(m.clips[0], 0.5f); rig.update()
        val s = Math.sqrt(0.5).toFloat()
        assertNear(s, rig.positions[0][3], "half x"); assertNear(1f + s, rig.positions[0][4], "half y")
    }

    @Test
    fun theRootCarriesTheArmAlong() {
        val m = AvatarGlb.parse(glb())
        val rig = AvatarRig(m)
        rig.rest(); rig.apply(m.clips[1], 1f); rig.update()
        assertNear(2f, rig.positions[0][1], "lifted by one")
        // Past the last key it holds the last value, and before the first the first.
        rig.rest(); rig.apply(m.clips[1], 9f); rig.update()
        assertNear(2f, rig.positions[0][1], "held")
        rig.rest(); rig.apply(m.clips[1], -3f); rig.update()
        assertNear(1f, rig.positions[0][1], "before")
    }

    @Test
    fun aBlendMixesTwoPoses() {
        val m = AvatarGlb.parse(glb())
        val rig = AvatarRig(m)
        rig.rest(); rig.apply(m.clips[1], 1f)
        val lifted = rig.snapshot()
        rig.rest()
        rig.blendFrom(lifted, 0.5f)
        rig.update()
        assertNear(1.5f, rig.positions[0][1], "half lifted")
        rig.rest(); rig.blendFrom(lifted, 1f); rig.update()
        assertNear(1f, rig.positions[0][1], "all current pose")
    }

    @Test
    fun theCameraKeepsTheFramedFigureInView() {
        val m = AvatarGlb.parse(glb())
        val rig = AvatarRig(m)
        val frame = FloatArray(6)
        rig.framing(intArrayOf(0, 1), frame)
        val vp = FloatArray(16)
        AvatarCamera.viewProjection(frame, 0.8f, 0f, vp)
        val b = FloatArray(6)
        for (clip in 0..1) for (t in listOf(0f, 0.5f, 1f)) {
            rig.rest(); rig.apply(m.clips[clip], t); rig.update(); rig.bounds(b)
            for (x in listOf(b[0], b[3])) for (y in listOf(b[1], b[4])) for (z in listOf(b[2], b[5])) {
                val w = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]
                val nx = (vp[0] * x + vp[4] * y + vp[8] * z + vp[12]) / w
                val ny = (vp[1] * x + vp[5] * y + vp[9] * z + vp[13]) / w
                assertTrue("x $nx at clip $clip t $t", nx in -1f..1f)
                assertTrue("y $ny at clip $clip t $t", ny in -1f..1f)
            }
        }
    }

    @Test
    fun theStandingFiguresHeadAndFeetFallInsideTheFrame() {
        val m = AvatarGlb.parse(glb())
        val rig = AvatarRig(m)
        val frame = FloatArray(6)
        rig.framing(intArrayOf(0, 1), frame)
        val standing = FloatArray(6)
        rig.rest(); rig.update(); rig.bounds(standing)
        val fit = AvatarCamera.fit(frame, standing, 1.5f)
        assertTrue("head ${fit.head}", fit.head in 0f..1f)
        assertTrue("feet ${fit.feet}", fit.feet in 0f..1f)
        assertTrue("the head is above the feet", fit.head < fit.feet)
    }

    @Test
    fun aFigureThatIsTheWholeFrameHasOnlyTheCamerasRoomRound() {
        // Tall and narrow, so its height decides the distance: the 8% the camera adds, split between the head and the feet.
        val b = floatArrayOf(-0.2f, 0f, -0.0005f, 0.2f, 1.8f, 0.0005f)
        val fit = AvatarCamera.fit(b, b, 1.5f)
        assertEquals(0.5f * (1f - 1f / 1.08f), fit.head, 0.002f)
        assertEquals(1f - fit.head, fit.feet, 0.002f)
    }

    @Test
    fun theFeetAreAcrossTheFrameWhereTheyStand() {
        val b = floatArrayOf(-0.2f, 0f, -0.0005f, 0.2f, 1.8f, 0.0005f)
        assertEquals(0.5f, AvatarCamera.fit(b, b, 1.5f).feetX, 0.001f)
        assertTrue(AvatarCamera.fit(b, b, 1.5f, 0.2f).feetX > 0.55f)
        assertTrue(AvatarCamera.fit(b, b, 1.5f, -0.2f).feetX < 0.45f)
    }

    @Test
    fun aFigureWavingHighLeavesTheStandingOneLowerInTheFrame() {
        // The same figure, but the frame also holds a hand raised a half a figure above its head.
        val standing = floatArrayOf(-0.2f, 0f, -0.0005f, 0.2f, 1.8f, 0.0005f)
        val waving = floatArrayOf(-0.2f, 0f, -0.0005f, 0.2f, 2.7f, 0.0005f)
        val alone = AvatarCamera.fit(standing, standing, 1.5f)
        val withWave = AvatarCamera.fit(waving, standing, 1.5f)
        assertTrue(withWave.head > alone.head)
        assertTrue(withWave.feet - withWave.head < alone.feet - alone.head)
    }

    @Test
    fun somethingThatIsNotAFigureIsRefused() {
        for (bad in listOf(ByteArray(0), ByteArray(64), "glTF but not really".toByteArray())) {
            try {
                AvatarGlb.parse(bad)
                fail("accepted ${bad.size} bytes")
            } catch (e: IllegalArgumentException) {
                // expected
            }
        }
        // A triangle that names a vertex that is not there.
        val g = glb()
        val broken = String(g, Charsets.ISO_8859_1).replace("\"count\":3,\"type\":\"SCALAR\"", "\"count\":6,\"type\":\"SCALAR\"")
        try {
            AvatarGlb.parse(broken.toByteArray(Charsets.ISO_8859_1))
            fail("accepted indices past the data")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun theJsonReaderTakesTheShapesAGlbUses() {
        @Suppress("UNCHECKED_CAST")
        val v = AvatarJson.parse("""{"a":[1,-2.5e1,true,null,"x\nA\"y"],"b":{}, "c":[]}""") as Map<String, Any?>
        val a = v["a"] as List<*>
        assertEquals(1.0, a[0])
        assertEquals(-25.0, a[1])
        assertEquals(true, a[2])
        assertEquals(null, a[3])
        assertEquals("x\nA\"y", a[4])
        assertTrue((v["b"] as Map<*, *>).isEmpty())
        assertTrue((v["c"] as List<*>).isEmpty())
    }

    /** A figure (a unit triangle) and a prop beside it, folded away to a millionth by its node's scale. */
    private fun withFoldedProp(propScale: Float): AvatarModel {
        val tri = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
        val uv = FloatArray(6)
        val nodes = listOf(
            AvatarNode("figure", -1, floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f, 1f), floatArrayOf(1f, 1f, 1f)),
            AvatarNode("prop", -1, floatArrayOf(50f, 0f, 0f), floatArrayOf(0f, 0f, 0f, 1f), floatArrayOf(propScale, propScale, propScale)),
        )
        val sets = listOf(
            AvatarVertices(0, -1, tri.copyOf(), uv, IntArray(0), FloatArray(0)),
            AvatarVertices(1, -1, tri.copyOf(), uv, IntArray(0), FloatArray(0)),
        )
        val prims = listOf(0, 1).map { AvatarPrimitive(it, intArrayOf(0, 1, 2), -1, floatArrayOf(1f, 1f, 1f, 1f), AvatarAlpha.OPAQUE, 0.5f, false) }
        return AvatarModel(nodes, intArrayOf(0, 1), emptyList(), sets, prims, emptyList(), emptyList(), emptyList())
    }

    @Test
    fun aPropFoldedAwayAtRestTakesNoRoomInTheBoundsOrTheFeet() {
        val rig = AvatarRig(withFoldedProp(1e-6f))
        val b = FloatArray(6)
        rig.bounds(b)
        assertNear(1f, b[3], "max x is the figure's, not the prop's far off")
        assertNear(0f, b[0], "min x")
        assertNear(0.5f, rig.footX(b), "the feet are the figure's")
    }

    @Test
    fun aPropAtItsFullSizeIsInTheBounds() {
        val rig = AvatarRig(withFoldedProp(1f))
        val b = FloatArray(6)
        rig.bounds(b)
        assertNear(51f, b[3], "max x reaches the prop")
    }

    @Test
    fun thePictureReachesTwiceAsFarToEachSideWhenItIsTwiceAsWide() {
        // A tall frame: the camera stands as far as the height needs, whatever the width of the picture.
        val frame = floatArrayOf(-0.5f, 0f, -0.3f, 0.5f, 1.8f, 0.3f)
        val narrow = AvatarCamera.halfWidth(frame, 1.5f)
        assertEquals(2f * narrow, AvatarCamera.halfWidth(frame, 3f), 1e-4f)
        // And that reach is where the picture's edge falls: a point that far from the middle, at the middle's depth, is on it.
        val vp = FloatArray(16)
        AvatarCamera.viewProjection(frame, 3f, 0f, vp)
        val x = AvatarCamera.halfWidth(frame, 3f)
        val y = 0.9f
        val z = 0f
        val w = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]
        assertEquals(1f, (vp[0] * x + vp[4] * y + vp[8] * z + vp[12]) / w, 1e-3f)
        assertEquals(-1f, (vp[0] * -x + vp[4] * y + vp[8] * z + vp[12]) / (vp[3] * -x + vp[7] * y + vp[11] * z + vp[15]), 1e-3f)
    }
}
