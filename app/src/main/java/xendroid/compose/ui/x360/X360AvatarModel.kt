package xendroid.compose.ui.x360

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/*
 * The Xbox 360 Experience's 3D avatar: a rigged, textured figure the player exports as a binary
 * glTF (.glb), for instance from 360sona (360sona.com, a fan-made rebuild of the console's avatar
 * editor). Nothing here ships a figure: the player chooses their own file.
 *
 * This file is plain Kotlin (no Android classes): reading the file, playing its animations and
 * skinning the mesh on the CPU. X360AvatarView.kt draws the result.
 */

/** One encoded picture (PNG or JPEG) from the file. */
internal class AvatarImage(val bytes: ByteArray)

/** A texture: which picture, and how it wraps (GL constants: 10497 repeat, 33071 clamp, 33648 mirror). */
internal class AvatarTexture(val image: Int, val wrapS: Int, val wrapT: Int)

/**
 * The vertices of one mesh as the file gives them. Primitives that share an accessor (a head's skin and
 * face) share one of these, so it is skinned once. [skin] is -1 for a mesh that just rides its node.
 */
internal class AvatarVertices(
    val node: Int,
    val skin: Int,
    val positions: FloatArray,
    val uvs: FloatArray,
    val joints: IntArray,
    val weights: FloatArray,
) {
    val count: Int get() = positions.size / 3
}

internal enum class AvatarAlpha { OPAQUE, MASK, BLEND }

/** One draw: triangles over a vertex set with a material. */
internal class AvatarPrimitive(
    val vertices: Int,
    val indices: IntArray,
    val texture: Int,
    val color: FloatArray,
    val alpha: AvatarAlpha,
    val cutoff: Float,
    val doubleSided: Boolean,
)

internal class AvatarSkin(val joints: IntArray, val inverseBind: FloatArray)

internal class AvatarNode(
    val name: String,
    val parent: Int,
    val translation: FloatArray,
    val rotation: FloatArray,
    val scale: FloatArray,
)

/** One animated property of one node. [path]: 0 translation, 1 rotation (quaternion), 2 scale. */
internal class AvatarChannel(
    val node: Int,
    val path: Int,
    val times: FloatArray,
    val values: FloatArray,
    val step: Boolean,
    /** Cubic-spline keys hold in-tangent, value, out-tangent; the value alone is used (linearly). */
    val cubic: Boolean,
)

internal class AvatarClip(val name: String, val duration: Float, val channels: List<AvatarChannel>)

internal class AvatarModel(
    val nodes: List<AvatarNode>,
    /** Parents before children. */
    val order: IntArray,
    val skins: List<AvatarSkin>,
    val vertexSets: List<AvatarVertices>,
    val primitives: List<AvatarPrimitive>,
    val textures: List<AvatarTexture>,
    val images: List<AvatarImage?>,
    val clips: List<AvatarClip>,
) {
    /** The first clip whose name contains one of [words] (any case), or -1. */
    fun clipNamed(vararg words: String): Int =
        clips.indexOfFirst { c -> words.any { c.name.contains(it, ignoreCase = true) } }
}

// ------------------------------------------------------------------------------------------ JSON

/** A small JSON reader: objects become maps, arrays lists, numbers doubles. */
internal object AvatarJson {
    fun parse(text: String): Any? {
        val r = Reader(text)
        val v = r.value()
        r.skip()
        require(r.i == text.length) { "stray text after the JSON" }
        return v
    }

    private class Reader(val s: String) {
        var i = 0

        fun skip() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun value(): Any? {
            skip()
            require(i < s.length) { "the JSON ends early" }
            val c = s[i]
            return when {
                c == '{' -> obj()
                c == '[' -> arr()
                c == '"' -> str()
                c == 't' -> lit("true", true)
                c == 'f' -> lit("false", false)
                c == 'n' -> lit("null", null)
                c == '-' || c.isDigit() -> num()
                else -> throw IllegalArgumentException("unexpected '$c' in the JSON")
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            require(s.startsWith(word, i)) { "bad JSON word" }
            i += word.length
            return v
        }

        private fun num(): Double {
            val from = i
            while (i < s.length && (s[i] in "+-.eE" || s[i].isDigit())) i++
            return s.substring(from, i).toDouble()
        }

        private fun str(): String {
            i++ // the opening quote
            val b = StringBuilder()
            while (true) {
                require(i < s.length) { "unterminated JSON string" }
                val c = s[i++]
                if (c == '"') return b.toString()
                if (c != '\\') { b.append(c); continue }
                require(i < s.length) { "unterminated JSON string" }
                when (val e = s[i++]) {
                    'n' -> b.append('\n')
                    't' -> b.append('\t')
                    'r' -> b.append('\r')
                    'b' -> b.append('\b')
                    'f' -> b.append('\u000C')
                    'u' -> {
                        require(i + 4 <= s.length) { "bad JSON escape" }
                        b.append(s.substring(i, i + 4).toInt(16).toChar())
                        i += 4
                    }
                    else -> b.append(e) // " \ /
                }
            }
        }

        private fun arr(): List<Any?> {
            i++
            val out = ArrayList<Any?>()
            skip()
            if (i < s.length && s[i] == ']') { i++; return out }
            while (true) {
                out.add(value())
                skip()
                require(i < s.length) { "the JSON ends early" }
                val c = s[i++]
                if (c == ']') return out
                require(c == ',') { "expected ',' in a JSON array" }
            }
        }

        private fun obj(): Map<String, Any?> {
            i++
            val out = LinkedHashMap<String, Any?>()
            skip()
            if (i < s.length && s[i] == '}') { i++; return out }
            while (true) {
                skip()
                require(i < s.length && s[i] == '"') { "expected a key in a JSON object" }
                val k = str()
                skip()
                require(i < s.length && s[i] == ':') { "expected ':' in a JSON object" }
                i++
                out[k] = value()
                skip()
                require(i < s.length) { "the JSON ends early" }
                val c = s[i++]
                if (c == '}') return out
                require(c == ',') { "expected ',' in a JSON object" }
            }
        }
    }
}



// The small accessors on parsed JSON.
@Suppress("UNCHECKED_CAST")
private fun Any?.jObj(): Map<String, Any?>? = this as? Map<String, Any?>
@Suppress("UNCHECKED_CAST")
private fun Any?.jList(): List<Any?>? = this as? List<Any?>
private fun Map<String, Any?>.jInt(k: String, d: Int = -1): Int = (this[k] as? Double)?.toInt() ?: d
private fun Map<String, Any?>.jFloat(k: String, d: Float): Float = (this[k] as? Double)?.toFloat() ?: d
private fun Map<String, Any?>.jFloats(k: String): FloatArray? =
    (this[k] as? List<*>)?.map { (it as? Double ?: return null).toFloat() }?.toFloatArray()
private fun Map<String, Any?>.jInts(k: String): IntArray =
    (this[k] as? List<*>)?.mapNotNull { (it as? Double)?.toInt() }?.toIntArray() ?: IntArray(0)
private fun Map<String, Any?>.jText(k: String): String? = this[k] as? String

// ------------------------------------------------------------------------------------------ GLB

internal object AvatarGlb {
    /** Largest file taken. */
    const val MAX_BYTES = 40L shl 20

    /** Reads a binary glTF 2.0. Throws [IllegalArgumentException] when it is not one, or is damaged. */
    fun parse(data: ByteArray): AvatarModel {
        require(data.size >= 20) { "too small for a .glb" }
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        require(buf.getInt(0) == 0x46546C67) { "not a .glb file" }
        require(buf.getInt(4) == 2) { "not glTF 2.0" }
        var json: String? = null
        var binStart = 0
        var binLength = 0
        var off = 12
        while (off + 8 <= data.size) {
            val len = buf.getInt(off)
            val type = buf.getInt(off + 4)
            val start = off + 8
            require(len >= 0 && start.toLong() + len <= data.size) { "damaged .glb chunk" }
            if (type == 0x4E4F534A && json == null) json = String(data, start, len, Charsets.UTF_8)
            if (type == 0x004E4942 && binLength == 0) { binStart = start; binLength = len }
            off = start + ((len + 3) and 3.inv())
        }
        require(json != null) { "no JSON in the .glb" }
        @Suppress("UNCHECKED_CAST")
        val root = AvatarJson.parse(json) as? Map<String, Any?> ?: throw IllegalArgumentException("bad glTF JSON")
        return Reader(root, data, binStart, binLength).model()
    }

    private class Reader(val root: Map<String, Any?>, val data: ByteArray, val binStart: Int, val binLength: Int) {
        private val accessors = root["accessors"].jList() ?: emptyList()
        private val views = root["bufferViews"].jList() ?: emptyList()
        private val cache = HashMap<Int, FloatArray>()

        /** An accessor's values as floats (integers normalised when the file says so). */
        fun read(index: Int): FloatArray {
            cache[index]?.let { return it }
            val a = accessors.getOrNull(index).jObj() ?: throw IllegalArgumentException("missing accessor $index")
            val count = a.jInt("count", 0)
            val comps = when (a.jText("type")) {
                "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT2" -> 4; "MAT3" -> 9; "MAT4" -> 16
                else -> throw IllegalArgumentException("bad accessor type")
            }
            val component = a.jInt("componentType")
            val size = when (component) { 5120, 5121 -> 1; 5122, 5123 -> 2; 5125, 5126 -> 4; else -> throw IllegalArgumentException("bad component type") }
            val normalized = a["normalized"] == true
            val out = FloatArray(count * comps)
            val viewIndex = a.jInt("bufferView")
            if (viewIndex >= 0 && count > 0) {
                val v = views.getOrNull(viewIndex).jObj() ?: throw IllegalArgumentException("missing bufferView")
                val viewOff = v.jInt("byteOffset", 0)
                val viewLen = v.jInt("byteLength", 0)
                val stride = v.jInt("byteStride", 0).takeIf { it > 0 } ?: (comps * size)
                val base0 = binStart + viewOff + a.jInt("byteOffset", 0)
                val end = binStart + viewOff + viewLen
                val last = base0.toLong() + (count - 1).toLong() * stride + comps.toLong() * size
                require(base0 >= binStart && last <= end && end <= binStart + binLength) { "accessor $index runs past its data" }
                val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until count) {
                    val base = base0 + i * stride
                    for (c in 0 until comps) {
                        val p = base + c * size
                        out[i * comps + c] = when (component) {
                            5126 -> b.getFloat(p)
                            5121 -> (b.get(p).toInt() and 0xFF).let { if (normalized) it / 255f else it.toFloat() }
                            5120 -> b.get(p).toInt().let { if (normalized) max(it / 127f, -1f) else it.toFloat() }
                            5123 -> (b.getShort(p).toInt() and 0xFFFF).let { if (normalized) it / 65535f else it.toFloat() }
                            5122 -> b.getShort(p).toInt().let { if (normalized) max(it / 32767f, -1f) else it.toFloat() }
                            else -> (b.getInt(p).toLong() and 0xFFFFFFFFL).toFloat()
                        }
                    }
                }
            }
            cache[index] = out
            return out
        }

        fun model(): AvatarModel {
            val nodeJson = root["nodes"].jList() ?: emptyList()
            val n = nodeJson.size
            val parent = IntArray(n) { -1 }
            val children = Array(n) { IntArray(0) }
            nodeJson.forEachIndexed { i, any ->
                val kids = any.jObj()?.jInts("children") ?: IntArray(0)
                children[i] = kids
                for (k in kids) if (k in 0 until n) parent[k] = i
            }
            val nodes = nodeJson.mapIndexed { i, any ->
                val o = any.jObj() ?: emptyMap()
                val t = floatArrayOf(0f, 0f, 0f)
                val r = floatArrayOf(0f, 0f, 0f, 1f)
                val s = floatArrayOf(1f, 1f, 1f)
                val m = o.jFloats("matrix")
                if (m != null && m.size == 16) decompose(m, t, r, s)
                else {
                    o.jFloats("translation")?.takeIf { it.size == 3 }?.copyInto(t)
                    o.jFloats("rotation")?.takeIf { it.size == 4 }?.copyInto(r)
                    o.jFloats("scale")?.takeIf { it.size == 3 }?.copyInto(s)
                }
                AvatarNode(o.jText("name") ?: "node$i", parent[i], t, r, s)
            }
            // Parents before children, from every node without a parent.
            val order = IntArray(n)
            var filled = 0
            val seen = BooleanArray(n)
            val stack = ArrayDeque<Int>()
            for (rootNode in 0 until n) {
                if (parent[rootNode] != -1) continue
                stack.addLast(rootNode)
                while (stack.isNotEmpty()) {
                    val x = stack.removeLast()
                    if (seen[x]) continue
                    seen[x] = true
                    order[filled++] = x
                    for (k in children[x].reversed()) if (k in 0 until n) stack.addLast(k)
                }
            }
            require(filled == n) { "the node tree loops" }

            val skins = (root["skins"].jList() ?: emptyList()).map { any ->
                val o = any.jObj() ?: emptyMap()
                val joints = o.jInts("joints")
                require(joints.all { it in 0 until n }) { "a joint is not a node" }
                val ibmIndex = o.jInt("inverseBindMatrices")
                val ibm = if (ibmIndex >= 0) read(ibmIndex) else FloatArray(0)
                val bind = FloatArray(joints.size * 16)
                for (j in joints.indices) {
                    if ((j + 1) * 16 <= ibm.size) System.arraycopy(ibm, j * 16, bind, j * 16, 16) else matIdentity(bind, j * 16)
                }
                AvatarSkin(joints, bind)
            }

            // Textures and pictures.
            val samplers = root["samplers"].jList() ?: emptyList()
            val textures = (root["textures"].jList() ?: emptyList()).map { any ->
                val o = any.jObj() ?: emptyMap()
                val sampler = o.jInt("sampler").let { samplers.getOrNull(it).jObj() }
                AvatarTexture(o.jInt("source"), sampler?.jInt("wrapS", 10497) ?: 10497, sampler?.jInt("wrapT", 10497) ?: 10497)
            }
            val images = (root["images"].jList() ?: emptyList()).map { any -> image(any.jObj() ?: emptyMap()) }

            // Meshes: one vertex set per distinct set of accessors on a node.
            val materials = root["materials"].jList() ?: emptyList()
            val meshes = root["meshes"].jList() ?: emptyList()
            val sets = ArrayList<AvatarVertices>()
            val setIndex = HashMap<String, Int>()
            val prims = ArrayList<AvatarPrimitive>()
            for (nodeIndex in 0 until n) {
                val o = nodeJson[nodeIndex].jObj() ?: continue
                val mesh = meshes.getOrNull(o.jInt("mesh")).jObj() ?: continue
                val skinIndex = o.jInt("skin").takeIf { it in skins.indices } ?: -1
                for (pAny in mesh["primitives"].jList() ?: emptyList()) {
                    val p = pAny.jObj() ?: continue
                    if (p.jInt("mode", 4) != 4) continue
                    val attrs = p["attributes"].jObj() ?: continue
                    val pos = attrs.jInt("POSITION")
                    if (pos < 0) continue
                    val uv = attrs.jInt("TEXCOORD_0")
                    val jt = attrs.jInt("JOINTS_0")
                    val wt = attrs.jInt("WEIGHTS_0")
                    val skinned = skinIndex >= 0 && skins[skinIndex].joints.isNotEmpty() && jt >= 0 && wt >= 0
                    val key = "$nodeIndex/$pos/$uv/${if (skinned) "$jt/$wt" else "-"}"
                    val vs = setIndex.getOrPut(key) {
                        val positions = read(pos)
                        val count = positions.size / 3
                        val uvs = if (uv >= 0) read(uv).takeIf { it.size == count * 2 } ?: FloatArray(count * 2) else FloatArray(count * 2)
                        var joints = IntArray(0)
                        var weights = FloatArray(0)
                        if (skinned) {
                            val jf = read(jt)
                            val wf = read(wt).copyOf()
                            require(jf.size == count * 4 && wf.size == count * 4) { "joints do not match the vertices" }
                            val limit = skins[skinIndex].joints.size
                            joints = IntArray(count * 4) { jf[it].toInt() }
                            require(joints.all { it in 0 until limit }) { "a vertex uses a joint that is not there" }
                            for (v in 0 until count) {
                                val sum = wf[v * 4] + wf[v * 4 + 1] + wf[v * 4 + 2] + wf[v * 4 + 3]
                                if (sum > 0f) for (k in 0..3) wf[v * 4 + k] /= sum
                            }
                            weights = wf
                        }
                        sets.add(AvatarVertices(nodeIndex, if (skinned) skinIndex else -1, positions, uvs, joints, weights))
                        sets.size - 1
                    }
                    val count = sets[vs].count
                    val idx = p.jInt("indices")
                    val indices = if (idx >= 0) read(idx).let { f -> IntArray(f.size) { f[it].toInt() } } else IntArray(count) { it }
                    require(indices.size % 3 == 0 && indices.all { it in 0 until count }) { "a triangle uses a vertex that is not there" }

                    val mat = materials.getOrNull(p.jInt("material")).jObj()
                    val pbr = mat?.get("pbrMetallicRoughness").jObj()
                    val tex = pbr?.get("baseColorTexture").jObj()?.jInt("index") ?: -1
                    val factor = pbr?.jFloats("baseColorFactor")?.takeIf { it.size == 4 } ?: floatArrayOf(1f, 1f, 1f, 1f)
                    val alpha = when (mat?.jText("alphaMode")) {
                        "MASK" -> AvatarAlpha.MASK
                        "BLEND" -> AvatarAlpha.BLEND
                        else -> AvatarAlpha.OPAQUE
                    }
                    prims.add(AvatarPrimitive(
                        vs, indices, tex.takeIf { it in textures.indices } ?: -1, factor, alpha,
                        mat?.jFloat("alphaCutoff", 0.5f) ?: 0.5f, mat?.get("doubleSided") == true,
                    ))
                }
            }

            // Animations.
            val clips = (root["animations"].jList() ?: emptyList()).mapIndexed { ci, any ->
                val o = any.jObj() ?: emptyMap()
                val samplersJson = o["samplers"].jList() ?: emptyList()
                var duration = 0f
                val channels = ArrayList<AvatarChannel>()
                for (cAny in o["channels"].jList() ?: emptyList()) {
                    val c = cAny.jObj() ?: continue
                    val target = c["target"].jObj() ?: continue
                    val node = target.jInt("node")
                    val path = when (target.jText("path")) { "translation" -> 0; "rotation" -> 1; "scale" -> 2; else -> continue }
                    if (node !in 0 until n) continue
                    val s = samplersJson.getOrNull(c.jInt("sampler")).jObj() ?: continue
                    val times = read(s.jInt("input"))
                    val values = read(s.jInt("output"))
                    val k = if (path == 1) 4 else 3
                    val mode = s.jText("interpolation") ?: "LINEAR"
                    val cubic = mode == "CUBICSPLINE"
                    require(values.size >= times.size * k * (if (cubic) 3 else 1)) { "animation keys are missing values" }
                    if (times.isEmpty()) continue
                    duration = max(duration, times[times.size - 1])
                    channels.add(AvatarChannel(node, path, times, values, mode == "STEP", cubic))
                }
                AvatarClip(o.jText("name") ?: "clip$ci", duration, channels)
            }
            return AvatarModel(nodes, order, skins, sets, prims, textures, images, clips)
        }

        private fun image(o: Map<String, Any?>): AvatarImage? {
            val view = o.jInt("bufferView")
            if (view >= 0) {
                val v = views.getOrNull(view).jObj() ?: return null
                val off = binStart + v.jInt("byteOffset", 0)
                val len = v.jInt("byteLength", 0)
                if (len <= 0 || off < binStart || off + len > binStart + binLength) return null
                return AvatarImage(data.copyOfRange(off, off + len))
            }
            val uri = o.jText("uri") ?: return null
            val comma = uri.indexOf(',')
            if (!uri.startsWith("data:") || comma < 0) return null
            return runCatching { AvatarImage(java.util.Base64.getDecoder().decode(uri.substring(comma + 1))) }.getOrNull()
        }
    }
}

// ------------------------------------------------------------------------------------------ maths

/** Column-major 4×4 matrices on float arrays, as GL and glTF have them. */
internal fun matIdentity(m: FloatArray, o: Int = 0) {
    for (i in 0 until 16) m[o + i] = if (i % 5 == 0) 1f else 0f
}

/** out = a × b (the three may not overlap). */
internal fun matMultiply(a: FloatArray, ao: Int, b: FloatArray, bo: Int, out: FloatArray, oo: Int) {
    for (c in 0 until 4) for (r in 0 until 4) {
        var s = 0f
        for (k in 0 until 4) s += a[ao + k * 4 + r] * b[bo + c * 4 + k]
        out[oo + c * 4 + r] = s
    }
}

/** out = translate × rotate × scale. */
internal fun matCompose(t: FloatArray, to: Int, q: FloatArray, qo: Int, s: FloatArray, so: Int, out: FloatArray, oo: Int) {
    val x = q[qo]; val y = q[qo + 1]; val z = q[qo + 2]; val w = q[qo + 3]
    val xx = x * x; val yy = y * y; val zz = z * z
    val xy = x * y; val xz = x * z; val yz = y * z
    val wx = w * x; val wy = w * y; val wz = w * z
    val sx = s[so]; val sy = s[so + 1]; val sz = s[so + 2]
    out[oo] = (1 - 2 * (yy + zz)) * sx; out[oo + 1] = 2 * (xy + wz) * sx; out[oo + 2] = 2 * (xz - wy) * sx; out[oo + 3] = 0f
    out[oo + 4] = 2 * (xy - wz) * sy; out[oo + 5] = (1 - 2 * (xx + zz)) * sy; out[oo + 6] = 2 * (yz + wx) * sy; out[oo + 7] = 0f
    out[oo + 8] = 2 * (xz + wy) * sz; out[oo + 9] = 2 * (yz - wx) * sz; out[oo + 10] = (1 - 2 * (xx + yy)) * sz; out[oo + 11] = 0f
    out[oo + 12] = t[to]; out[oo + 13] = t[to + 1]; out[oo + 14] = t[to + 2]; out[oo + 15] = 1f
}

/** Splits a node's matrix into translation, rotation and scale (no shear). */
private fun decompose(m: FloatArray, t: FloatArray, q: FloatArray, s: FloatArray) {
    t[0] = m[12]; t[1] = m[13]; t[2] = m[14]
    var sx = sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2])
    val sy = sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6])
    val sz = sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10])
    // A mirrored matrix: put the flip on one axis.
    val det = m[0] * (m[5] * m[10] - m[6] * m[9]) - m[4] * (m[1] * m[10] - m[2] * m[9]) + m[8] * (m[1] * m[6] - m[2] * m[5])
    if (det < 0f) sx = -sx
    s[0] = sx; s[1] = sy; s[2] = sz
    if (sx == 0f || sy == 0f || sz == 0f) { q[0] = 0f; q[1] = 0f; q[2] = 0f; q[3] = 1f; return }
    val r00 = m[0] / sx; val r10 = m[1] / sx; val r20 = m[2] / sx
    val r01 = m[4] / sy; val r11 = m[5] / sy; val r21 = m[6] / sy
    val r02 = m[8] / sz; val r12 = m[9] / sz; val r22 = m[10] / sz
    val trace = r00 + r11 + r22
    if (trace > 0f) {
        val k = sqrt(trace + 1f) * 2f
        q[3] = 0.25f * k; q[0] = (r21 - r12) / k; q[1] = (r02 - r20) / k; q[2] = (r10 - r01) / k
    } else if (r00 > r11 && r00 > r22) {
        val k = sqrt(1f + r00 - r11 - r22) * 2f
        q[3] = (r21 - r12) / k; q[0] = 0.25f * k; q[1] = (r01 + r10) / k; q[2] = (r02 + r20) / k
    } else if (r11 > r22) {
        val k = sqrt(1f + r11 - r00 - r22) * 2f
        q[3] = (r02 - r20) / k; q[0] = (r01 + r10) / k; q[1] = 0.25f * k; q[2] = (r12 + r21) / k
    } else {
        val k = sqrt(1f + r22 - r00 - r11) * 2f
        q[3] = (r10 - r01) / k; q[0] = (r02 + r20) / k; q[1] = (r12 + r21) / k; q[2] = 0.25f * k
    }
}

private fun normalize(q: FloatArray, o: Int) {
    val len = sqrt(q[o] * q[o] + q[o + 1] * q[o + 1] + q[o + 2] * q[o + 2] + q[o + 3] * q[o + 3])
    if (len < 1e-8f) { q[o] = 0f; q[o + 1] = 0f; q[o + 2] = 0f; q[o + 3] = 1f; return }
    for (i in 0 until 4) q[o + i] /= len
}

/** Spherical blend of two quaternions into [out] (shortest way round). */
private fun slerp(a: FloatArray, ao: Int, b: FloatArray, bo: Int, f: Float, out: FloatArray, oo: Int) {
    var dot = a[ao] * b[bo] + a[ao + 1] * b[bo + 1] + a[ao + 2] * b[bo + 2] + a[ao + 3] * b[bo + 3]
    val sign = if (dot < 0f) -1f else 1f
    dot = abs(dot)
    val wa: Float
    val wb: Float
    if (dot > 0.9995f) {
        wa = 1f - f; wb = f
    } else {
        val theta = acos(dot.coerceAtMost(1f))
        val sinTheta = sin(theta)
        wa = sin((1f - f) * theta) / sinTheta
        wb = sin(f * theta) / sinTheta
    }
    for (i in 0 until 4) out[oo + i] = wa * a[ao + i] + sign * wb * b[bo + i]
    normalize(out, oo)
}

// ------------------------------------------------------------------------------------------ rig

/**
 * A figure being posed: the nodes' local transforms, the world matrices and joint matrices from
 * them, and the skinned vertex positions. Not thread-safe; one thread drives it.
 */
internal class AvatarRig(val model: AvatarModel) {
    private val n = model.nodes.size
    private val lt = FloatArray(3 * n)
    private val lr = FloatArray(4 * n)
    private val ls = FloatArray(3 * n)
    private val world = FloatArray(16 * n)
    private val joints = model.skins.map { FloatArray(it.joints.size * 16) }
    private val scratch = FloatArray(16)

    /** The skinned positions of each of the model's vertex sets, updated by [update]. */
    val positions: List<FloatArray> = model.vertexSets.map { it.positions.copyOf() }

    init {
        rest()
        update()
    }

    /** Back to the nodes' own transforms (the pose the file was exported in). */
    fun rest() {
        for (i in 0 until n) {
            val node = model.nodes[i]
            node.translation.copyInto(lt, 3 * i)
            node.rotation.copyInto(lr, 4 * i)
            node.scale.copyInto(ls, 3 * i)
        }
    }

    /** Lays [clip] at [time] seconds over the current pose (only what it animates changes). */
    fun apply(clip: AvatarClip, time: Float) {
        for (c in clip.channels) {
            val k = if (c.path == 1) 4 else 3
            val dest = when (c.path) { 0 -> lt; 1 -> lr; else -> ls }
            sample(c, time, k, dest, c.node * k)
            if (c.path == 1) normalize(lr, 4 * c.node)
        }
    }

    private fun sample(c: AvatarChannel, time: Float, k: Int, out: FloatArray, oo: Int) {
        val times = c.times
        val last = times.size - 1
        fun at(key: Int) = if (c.cubic) (key * 3 + 1) * k else key * k
        if (last == 0 || time <= times[0]) { c.values.copyInto(out, oo, at(0), at(0) + k); return }
        if (time >= times[last]) { c.values.copyInto(out, oo, at(last), at(last) + k); return }
        var lo = 0
        var hi = last
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (times[mid] <= time) lo = mid else hi = mid
        }
        if (c.step) { c.values.copyInto(out, oo, at(lo), at(lo) + k); return }
        val span = times[lo + 1] - times[lo]
        val f = if (span > 0f) (time - times[lo]) / span else 0f
        if (c.path == 1) slerp(c.values, at(lo), c.values, at(lo + 1), f, out, oo)
        else for (i in 0 until k) out[oo + i] = c.values[at(lo) + i] + (c.values[at(lo + 1) + i] - c.values[at(lo) + i]) * f
    }

    /** The whole current pose, to blend from later. */
    fun snapshot(): FloatArray = FloatArray(lt.size + lr.size + ls.size).also {
        lt.copyInto(it, 0)
        lr.copyInto(it, lt.size)
        ls.copyInto(it, lt.size + lr.size)
    }

    /** Mixes a [snapshot] into the current pose: 0 is all the snapshot, 1 all the current pose. */
    fun blendFrom(from: FloatArray, amount: Float) {
        if (amount >= 1f) return
        val f = amount.coerceIn(0f, 1f)
        for (i in 0 until 3 * n) {
            lt[i] = from[i] + (lt[i] - from[i]) * f
            ls[i] = from[3 * n + 4 * n + i] + (ls[i] - from[3 * n + 4 * n + i]) * f
        }
        val tmp = FloatArray(4)
        for (i in 0 until n) {
            slerp(from, 3 * n + 4 * i, lr, 4 * i, f, tmp, 0)
            tmp.copyInto(lr, 4 * i)
        }
    }

    /** World matrices, joint matrices and the skinned positions for the current pose. */
    fun update() {
        for (i in model.order) {
            val p = model.nodes[i].parent
            if (p < 0) matCompose(lt, 3 * i, lr, 4 * i, ls, 3 * i, world, 16 * i)
            else {
                matCompose(lt, 3 * i, lr, 4 * i, ls, 3 * i, scratch, 0)
                matMultiply(world, 16 * p, scratch, 0, world, 16 * i)
            }
        }
        for ((s, skin) in model.skins.withIndex()) {
            for (j in skin.joints.indices) matMultiply(world, 16 * skin.joints[j], skin.inverseBind, 16 * j, joints[s], 16 * j)
        }
        for ((v, vs) in model.vertexSets.withIndex()) {
            val out = positions[v]
            val src = vs.positions
            if (vs.skin < 0) {
                val w = 16 * vs.node
                for (i in 0 until vs.count) {
                    val x = src[3 * i]; val y = src[3 * i + 1]; val z = src[3 * i + 2]
                    out[3 * i] = world[w] * x + world[w + 4] * y + world[w + 8] * z + world[w + 12]
                    out[3 * i + 1] = world[w + 1] * x + world[w + 5] * y + world[w + 9] * z + world[w + 13]
                    out[3 * i + 2] = world[w + 2] * x + world[w + 6] * y + world[w + 10] * z + world[w + 14]
                }
                continue
            }
            val jm = joints[vs.skin]
            for (i in 0 until vs.count) {
                val x = src[3 * i]; val y = src[3 * i + 1]; val z = src[3 * i + 2]
                var ox = 0f; var oy = 0f; var oz = 0f; var total = 0f
                for (k in 0..3) {
                    val w = vs.weights[4 * i + k]
                    if (w == 0f) continue
                    val m = 16 * vs.joints[4 * i + k]
                    ox += w * (jm[m] * x + jm[m + 4] * y + jm[m + 8] * z + jm[m + 12])
                    oy += w * (jm[m + 1] * x + jm[m + 5] * y + jm[m + 9] * z + jm[m + 13])
                    oz += w * (jm[m + 2] * x + jm[m + 6] * y + jm[m + 10] * z + jm[m + 14])
                    total += w
                }
                if (total == 0f) { ox = x; oy = y; oz = z }
                out[3 * i] = ox; out[3 * i + 1] = oy; out[3 * i + 2] = oz
            }
        }
    }

    /**
     * Bounds to frame the camera on, so the figure stays in view while [clips] play: centred on the first
     * clip's first frame, wide enough for the widest any of them gets (arms out), as minX, minY, minZ,
     * maxX, maxY, maxZ. Leaves the rig in its rest pose.
     */
    fun framing(clips: IntArray, out: FloatArray) {
        val b = FloatArray(6)
        val u = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        var cx = 0f
        var first = true
        for (ci in clips) {
            val clip = model.clips.getOrNull(ci) ?: continue
            var t = 0f
            while (true) {
                rest(); apply(clip, t); update(); bounds(b)
                if (first) { cx = (b[0] + b[3]) / 2f; first = false }
                for (a in 0..2) { u[a] = min(u[a], b[a]); u[3 + a] = max(u[3 + a], b[3 + a]) }
                if (t >= clip.duration) break
                t = min(t + 0.2f, clip.duration)
            }
        }
        if (first) { rest(); update(); bounds(out); return }
        val half = max(cx - u[0], u[3] - cx)
        out[0] = cx - half; out[1] = u[1]; out[2] = u[2]
        out[3] = cx + half; out[4] = u[4]; out[5] = u[5]
        rest(); update()
    }

    /**
     * Which vertices of each set are part of something that can be seen. A prop on its own skeleton (the props
     * 360sona exports) is folded away to nothing at rest, its joints scaled down to a thousandth or less, so its
     * vertices crowd into points all round the figure: they take no room on the screen, but would stretch the
     * bounds and drag the feet's place. A vertex counts when a triangle on it has an edge of at least
     * [MIN_EDGE], about a pixel at the size the figure is drawn.
     */
    private fun seen(): Array<BooleanArray> {
        val seen = Array(model.vertexSets.size) { BooleanArray(model.vertexSets[it].count) }
        val limit = MIN_EDGE * MIN_EDGE
        for (p in model.primitives) {
            val pos = positions[p.vertices]
            val mark = seen[p.vertices]
            val ix = p.indices
            fun far(a: Int, b: Int): Boolean {
                val dx = pos[3 * a] - pos[3 * b]
                val dy = pos[3 * a + 1] - pos[3 * b + 1]
                val dz = pos[3 * a + 2] - pos[3 * b + 2]
                return dx * dx + dy * dy + dz * dz >= limit
            }
            var t = 0
            while (t + 2 < ix.size) {
                val a = ix[t]; val b = ix[t + 1]; val c = ix[t + 2]
                if (far(a, b) || far(b, c) || far(a, c)) { mark[a] = true; mark[b] = true; mark[c] = true }
                t += 3
            }
        }
        return seen
    }

    /**
     * Where the figure's feet are, as an x: the middle of what lies within [reach] (a share of its height) of
     * its lowest point, given its [bounds] (see [bounds]) in the current pose.
     */
    fun footX(bounds: FloatArray, reach: Float = 0.04f): Float {
        val limit = bounds[1] + (bounds[4] - bounds[1]) * reach
        val seen = seen()
        var sum = 0.0
        var n = 0
        for ((v, pos) in positions.withIndex()) {
            val mark = seen[v]
            for (i in 0 until pos.size / 3) if (mark[i] && pos[3 * i + 1] <= limit) { sum += pos[3 * i]; n++ }
        }
        return if (n > 0) (sum / n).toFloat() else (bounds[0] + bounds[3]) / 2f
    }

    /** Fills [out] with minX, minY, minZ, maxX, maxY, maxZ of everything drawn that can be seen, in the current pose. */
    fun bounds(out: FloatArray) {
        out[0] = Float.MAX_VALUE; out[1] = Float.MAX_VALUE; out[2] = Float.MAX_VALUE
        out[3] = -Float.MAX_VALUE; out[4] = -Float.MAX_VALUE; out[5] = -Float.MAX_VALUE
        val seen = seen()
        for ((v, pos) in positions.withIndex()) {
            val mark = seen[v]
            for (i in 0 until pos.size / 3) {
                if (!mark[i]) continue
                for (a in 0..2) {
                    out[a] = min(out[a], pos[3 * i + a])
                    out[3 + a] = max(out[3 + a], pos[3 * i + a])
                }
            }
        }
        if (out[0] > out[3]) for (i in 0..5) out[i] = 0f
    }

    private companion object {
        /** The shortest edge, in metres, that makes a triangle count as seen (see [seen]). */
        const val MIN_EDGE = 0.0015f
    }
}

// ------------------------------------------------------------------------------------------ camera

/**
 * Where a standing figure's head and feet fall in the view [AvatarCamera] frames, as fractions of the
 * view's height from its top (and [feetX], where its feet are across the view, from its left). The frame keeps room for every pose the figure takes (an arm waved high or
 * held wide), so the standing figure does not fill it; the page needs these to put the feet where it wants
 * them and to draw the shadow under them.
 */
internal class AvatarFit(val head: Float, val feet: Float, val feetX: Float = 0.5f) {
    companion object {
        /** The plain figure drawn in place of an avatar: the top of its head and the soles of its feet, in the middle. */
        val FIGURE = AvatarFit(0.045f, 0.94f)
    }
}

internal object AvatarCamera {
    private const val FOV = 24f * (PI.toFloat() / 180f)

    /**
     * The view-projection matrix (column-major) that frames a figure with [bounds] (see [AvatarRig.bounds])
     * in a view [aspect] wide to tall, looking at its front (+Z) with a little room round it. [yaw] turns the
     * figure about its upright axis, in radians.
     */
    fun viewProjection(bounds: FloatArray, aspect: Float, yaw: Float, out: FloatArray) {
        val cx = (bounds[0] + bounds[3]) / 2f
        val cy = (bounds[1] + bounds[4]) / 2f
        val cz = (bounds[2] + bounds[5]) / 2f
        val height = max(bounds[4] - bounds[1], 0.01f)
        val depth = max(bounds[5] - bounds[2], 0.01f)
        val half = tan(FOV / 2f)
        val a = max(aspect, 0.05f)
        val dist = distance(bounds, aspect)
        val near = max(dist - depth * 1.5f - height, dist * 0.05f)
        val far = dist + depth * 1.5f + height
        val f = 1f / half
        val proj = FloatArray(16)
        proj[0] = f / a; proj[5] = f; proj[10] = (far + near) / (near - far); proj[11] = -1f; proj[14] = 2f * far * near / (near - far)
        // view = translate(0, 0, -dist) × rotateY(yaw) × translate(-centre)
        val c = kotlin.math.cos(yaw); val s = sin(yaw)
        val view = FloatArray(16)
        matIdentity(view)
        view[0] = c; view[2] = -s; view[8] = s; view[10] = c
        view[12] = -(c * cx + s * cz)
        view[13] = -cy
        view[14] = -(-s * cx + c * cz) - dist
        matMultiply(proj, 0, view, 0, out, 0)
    }

    /** How far the camera stands from the middle of [bounds] to frame them in a view [aspect] wide to tall. */
    private fun distance(bounds: FloatArray, aspect: Float): Float {
        val height = max(bounds[4] - bounds[1], 0.01f)
        val width = max(bounds[3] - bounds[0], 0.01f)
        val depth = max(bounds[5] - bounds[2], 0.01f)
        val half = tan(FOV / 2f)
        val a = max(aspect, 0.05f)
        return max(height * 0.5f * 1.08f / half, width * 0.5f * 1.15f / (half * a)) + depth * 0.5f
    }

    /**
     * How far the picture reaches to each side of the middle of [bounds], in the model's own units, at the depth of
     * the figure: the left edge is [bounds]'s middle minus this, the right edge plus it. A figure that walks with the
     * root of its skeleton is out of the picture once its bounds are past either edge.
     */
    fun halfWidth(bounds: FloatArray, aspect: Float): Float = distance(bounds, aspect) * tan(FOV / 2f) * max(aspect, 0.05f)

    /**
     * Where a figure with [standing] bounds (see [AvatarRig.bounds]) has its head and feet in a view
     * [aspect] wide to tall that frames [frame] as [viewProjection] does.
     */
    fun fit(frame: FloatArray, standing: FloatArray, aspect: Float, footX: Float = (standing[0] + standing[3]) / 2f): AvatarFit {
        val m = FloatArray(16)
        viewProjection(frame, aspect, 0f, m)
        val z = (standing[2] + standing[5]) / 2f
        fun at(y: Float): Float {
            val clipY = m[1] * footX + m[5] * y + m[9] * z + m[13]
            val w = m[3] * footX + m[7] * y + m[11] * z + m[15]
            return (1f - clipY / w) / 2f
        }
        val clipX = m[0] * footX + m[4] * standing[1] + m[8] * z + m[12]
        val wFeet = m[3] * footX + m[7] * standing[1] + m[11] * z + m[15]
        return AvatarFit(head = at(standing[4]), feet = at(standing[1]), feetX = (clipX / wFeet + 1f) / 2f)
    }
}
