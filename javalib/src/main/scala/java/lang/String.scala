package java.lang

import java.io.Serializable
import java.lang.constant.{Constable, ConstantDesc}
import java.nio._
import java.nio.charset._
import java.util.ScalaOps._
import java.util._
import java.util.function.Consumer
import java.util.regex._
import java.util.{stream => jus}
import java.{lang => jl}

import scala.annotation.{switch, tailrec}

import scalanative.libc.string.{memchr, memcmp}
import scalanative.runtime.{ByteArray, Intrinsics}
import scalanative.unsafe._
import scalanative.unsigned._

import _String.{_string2string, string2_string}

final class _String()
    extends Serializable
    with Comparable[_String]
    with CharSequence
    with Constable
    with ConstantDesc {
  // offset and count are UTF-16 code units. Wide strings store low byte first.
  protected[_String] var value: Array[scala.Byte] =
    "".asInstanceOf[_String].value
  protected[_String] var offset: Int = 0
  protected[_String] var count: Int = 0
  protected[_String] var cachedHashCode: Int = _
  protected[_String] var coder: scala.Byte = 0

  @inline
  private def thisString: String =
    this.asInstanceOf[String]

  @inline private def unitAt(index: Int): Char = {
    val bytes = value.asInstanceOf[ByteArray]
    val at = (offset + index) << coder
    val low = Intrinsics.loadByte(bytes.atRawUnsafe(at)) & 0xff
    if (coder == 0) low.toChar
    else (low | (Intrinsics.loadByte(bytes.atRawUnsafe(at + 1)) << 8)).toChar
  }

  private def initChars(chars: Array[Char], start: Int, length: Int): Unit = {
    if (length == 0) return
    var latin = 0
    while (latin < length && chars(start + latin) <= 0xff) latin += 1
    coder = if (latin == length) 0 else 1
    count = length
    // Reading through chars below keeps the source array live across allocation.
    value = _String.allocateBytes(length, coder)
    val dest = value
    var i = 0
    if (coder == 0) {
      while (i < length) {
        dest(i) = chars(start + i).toByte
        i += 1
      }
    } else {
      while (i < length) {
        val ch = chars(start + i)
        dest(i * 2) = ch.toByte
        dest(i * 2 + 1) = (ch >> 8).toByte
        i += 1
      }
    }
  }

  private def initDecoded(chars: CharBuffer): Unit = {
    val n = chars.remaining()
    if (chars.hasArray())
      initChars(chars.array(), chars.arrayOffset() + chars.position(), n)
    else {
      val array = new Array[Char](n)
      chars.get(array)
      initChars(array, 0, n)
    }
  }

  def this(data: Array[scala.Byte], high: Int, start: Int, length: Int) = {
    this()
    if (start < 0 || length < 0 || start > data.length - length)
      throw new StringIndexOutOfBoundsException()
    count = length
    if ((high & 0xff) == 0 || length == 0) {
      value = Arrays.copyOfRange(data, start, start + length)
    } else {
      coder = 1
      value = _String.allocateBytes(length, coder)
      var i = 0
      while (i < length) {
        value(i * 2) = data(start + i)
        value(i * 2 + 1) = high.toByte
        i += 1
      }
    }
  }

  def this(
      data: Array[scala.Byte],
      start: Int,
      length: Int,
      encoding: Charset
  ) = {
    this()
    if (start >= 0 && length >= 0 && start <= data.length - length &&
        ((encoding eq StandardCharsets.ISO_8859_1) ||
        (((encoding eq StandardCharsets.UTF_8) ||
          (encoding eq StandardCharsets.US_ASCII)) &&
        _String.isAscii(data, start, length)))) {
      value = Arrays.copyOfRange(data, start, start + length)
      count = length
    } else {
      initDecoded(encoding.decode(ByteBuffer.wrap(data, start, length)))
    }
  }

  def this(
      data: Array[scala.Byte],
      start: Int,
      length: Int,
      encoding: _String
  ) = {
    this(
      data,
      start,
      length,
      try {
        Charset.forName(Objects.requireNonNull(encoding))
      } catch {
        case e: UnsupportedCharsetException =>
          throw new java.io.UnsupportedEncodingException(encoding)
      }
    )
  }

  def this(data: Array[scala.Byte], start: Int, length: Int) =
    this(data, start, length, Charset.defaultCharset())

  def this(data: Array[scala.Byte], high: Int) =
    this(data, high, 0, data.length)

  def this(data: Array[scala.Byte], encoding: _String) =
    this(data, 0, data.length, encoding)

  def this(data: Array[scala.Byte], encoding: Charset) =
    this(data, 0, data.length, encoding)

  def this(data: Array[scala.Byte]) =
    this(data, 0, data.length)

  def this(data: Array[Char], start: Int, length: Int) = {
    this()
    if (start >= 0 && 0 <= length && length <= data.length - start) {
      initChars(data, start, length)
    } else {
      throw new StringIndexOutOfBoundsException()
    }
  }

  def this(data: Array[Char]) =
    this(data, 0, data.length)

  private[lang] def this(start: Int, length: Int, data: Array[Char]) =
    this(data, start, length)

  // Views share the immutable byte array. Their coder belongs to the backing array.
  private def this(
      start: Int,
      length: Int,
      data: Array[scala.Byte],
      encoding: scala.Byte
  ) = {
    this()
    value = data
    offset = start
    count = length
    coder = encoding
  }

  def this(string: _String) =
    this(string.offset, string.count, string.value, string.coder)

  def this(sb: StringBuffer) = {
    this()
    sb.synchronized { initChars(sb.getValue(), 0, sb.length()) }
  }

  def this(codePoints: Array[Int], offset: Int, count: Int) = {
    this()
    if (offset < 0 || count < 0 || offset > codePoints.length - count) {
      throw new StringIndexOutOfBoundsException()
    } else {
      var i = offset
      val end = offset + count
      var units = count
      var wide = false
      while (i < end) {
        val cp = codePoints(i)
        if (!Character.isValidCodePoint(cp))
          throw new IllegalArgumentException()
        if (cp > 0xff) wide = true
        if (cp > 0xffff) units += 1
        i += 1
      }
      coder = if (wide) 1 else 0
      this.count = units
      value = _String.allocateBytes(units, coder)
      var pos = 0
      i = offset
      while (i < end) {
        val cp = codePoints(i)
        if (coder == 0) {
          value(pos) = cp.toByte
          pos += 1
        } else if (cp <= 0xffff) {
          _String.putWide(value, pos, cp.toChar)
          pos += 1
        } else {
          _String.putWide(value, pos, Character.highSurrogate(cp))
          _String.putWide(value, pos + 1, Character.lowSurrogate(cp))
          pos += 2
        }
        i += 1
      }
    }
  }

  def this(sb: java.lang.StringBuilder) = {
    this()
    initChars(sb.getValue(), 0, sb.length())
  }

  // Extended API
  def this(data: ByteBuffer, encoding: Charset) = {
    this()
    initDecoded(encoding.decode(data))
  }

  def charAt(index: Int): Char = {
    if (0 <= index && index < count) {
      unitAt(index)
    } else {
      throw new StringIndexOutOfBoundsException(
        s"String index out of range: $index"
      )
    }
  }

  private def toLowerCase(ch: Char): Char =
    Character.toLowerCase(ch)

  private def toUpperCase(ch: Char): Char =
    Character.toUpperCase(ch)

  def compareTo(string: _String): Int = {
    val n = Math.min(count, string.count)
    var i = 0
    while (i < n) {
      val diff = unitAt(i) - string.unitAt(i)
      if (diff != 0) return diff
      i += 1
    }
    count - string.count
  }

  def compareToIgnoreCase(str: _String): Int = {
    val end = Math.min(count, str.count)
    var i = 0
    while (i < end) {
      val cmp = caseFold(this.charAt(i)) - caseFold(str.charAt(i))
      if (cmp != 0) {
        return cmp
      }
      i += 1
    }
    count - str.count
  }

  private def copyToBytes(
      dst: Array[scala.Byte],
      start: Int,
      dstCoder: scala.Byte
  ): Unit = {
    if (dstCoder == coder) {
      System.arraycopy(
        value,
        offset << coder,
        dst,
        start << coder,
        count << coder
      )
    } else {
      var i = 0
      while (i < count) {
        _String.putWide(dst, start + i, unitAt(i))
        i += 1
      }
    }
  }

  def concat(string: _String): _String = {
    if (string.count == 0) this
    else if (count == 0) string
    else {
      val n = count + string.count
      val encoding = (coder | string.coder).toByte
      val bytes = _String.allocateBytes(n, encoding)
      copyToBytes(bytes, 0, encoding)
      string.copyToBytes(bytes, count, encoding)
      new _String(0, n, bytes, encoding)
    }
  }

  private def sameRegion(
      start: Int,
      other: _String,
      otherStart: Int,
      n: Int
  ): scala.Boolean = {
    if (coder == other.coder) {
      val left = value.at((offset + start) << coder)
      val right = other.value.at((other.offset + otherStart) << coder)
      memcmp(left, right, (n << coder).toUInt) == 0
    } else {
      var i = 0
      while (i < n && unitAt(start + i) == other.unitAt(otherStart + i)) i += 1
      i == n
    }
  }

  def endsWith(suffix: _String): scala.Boolean =
    regionMatches(false, count - suffix.count, suffix, 0, suffix.count)

  override def equals(obj: Any): scala.Boolean = obj match {
    case s: _String =>
      if (s eq this) {
        true
      } else {
        val thisCount = this.count
        val thatCount = s.count
        if (thisCount != thatCount) {
          false
        } else if (thisCount == 0 && thatCount == 0) {
          true
        } else {
          val thisHash = this.cachedHashCode
          val thatHash = s.cachedHashCode
          if (thisHash != thatHash && thisHash != 0 && thatHash != 0) {
            false
          } else {
            sameRegion(0, s, 0, count)
          }
        }
      }
    case _ =>
      false
  }

  // Ported from Scala.js commit: 37df9c2ea dated: 2025-06-30
  @inline
  def equalsIgnoreCase(anotherString: String): scala.Boolean = {
    val len = length()
    if (anotherString == null || anotherString.length() != len) {
      false
    } else {
      var i = 0
      while (i != len) {
        if (caseFold(this.charAt(i)) != caseFold(anotherString.charAt(i)))
          return false
        i += 1
      }
      true
    }
  }

  /** Performs case folding of a single character for use by `equalsIgnoreCase`
   *  and `compareToIgnoreCase`.
   *
   *  This implementation respects the specification of those two methods,
   *  although that behavior does not generally conform to Unicode Case Folding.
   *
   *  Ported from Scala.js commit: 37df9c2ea dated: 2025-06-30
   */
  @inline private def caseFold(c: Char): Char =
    Character.toLowerCase(Character.toUpperCase(c))

  /** @since Java 12 */
  def formatted(args: Array[AnyRef]): String = {
    /* Delegating to the companion static method costs a call but
     * preserves a Single Point of Truth and ensures identical output.
     *
     * Attention!: Using "String.format", no leading underbar, will
     * use the wrong entry point and bring woe.
     */

    _String.format(this, args) // Must use underbarString.format()
  }

  def getBytes(): Array[scala.Byte] = getBytes(Charset.defaultCharset())

  @Deprecated
  def getBytes(
      start: Int,
      _end: Int,
      data: Array[scala.Byte],
      _index: Int
  ): Unit = {
    if (start < 0 || _end < start || _end > count)
      throw new StringIndexOutOfBoundsException()
    val n = _end - start
    if (n != 0) {
      if (_index < 0 || _index > data.length - n)
        throw new StringIndexOutOfBoundsException()
      if (coder == 0) System.arraycopy(value, offset + start, data, _index, n)
      else {
        val src = value.at((offset + start) << 1)
        val dst = data.at(_index)
        var i = 0
        while (i < n) {
          dst(i) = src(i << 1)
          i += 1
        }
      }
    }
  }

  def getBytes(encoding: _String): Array[scala.Byte] = {
    val charset =
      try {
        Charset.forName(encoding)
      } catch {
        case e: UnsupportedCharsetException =>
          throw new java.io.UnsupportedEncodingException(encoding)
      }
    getBytes(charset)
  }

  def getBytes(encoding: Charset): Array[scala.Byte] = {
    if (coder == 0 && ((encoding eq StandardCharsets.ISO_8859_1) ||
        (((encoding eq StandardCharsets.UTF_8) ||
          (encoding eq StandardCharsets.US_ASCII)) &&
        _String.isAscii(value, offset, count)))) {
      Arrays.copyOfRange(value, offset, offset + count)
    } else {
      val buffer = encoding.encode(CharBuffer.wrap(toCharArray()))
      val bytes = new Array[scala.Byte](buffer.remaining())
      buffer.get(bytes)
      bytes
    }
  }

  def getChars(start: Int, end: Int, buffer: Array[Char], index: Int): Unit = {
    if (0 <= start && start <= end && end <= count) {
      val n = end - start
      if (index < 0 || index > buffer.length - n)
        throw new ArrayIndexOutOfBoundsException(index)
      if (n > 0) {
        val src = value.at((offset + start) << coder)
        val dest = buffer.at(index)
        var i = 0
        if (coder == 0) {
          while (i < n) {
            dest(i) = (src(i) & 0xff).toChar
            i += 1
          }
        } else {
          while (i < n) {
            dest(i) = ((src(i * 2) & 0xff) | (src(i * 2 + 1) << 8)).toChar
            i += 1
          }
        }
      }
    } else {
      throw new StringIndexOutOfBoundsException()
    }
  }

  // Update StringLowering::stringHashCode whenever you change this method.
  override def hashCode(): Int = {
    val currentHashCode = cachedHashCode
    if (currentHashCode == 0) {
      if (count == 0) {
        0
      } else {
        var hash = 0
        var i = 0
        while (i < count) {
          hash = unitAt(i) + ((hash << 5) - hash)
          i += 1
        }
        cachedHashCode = hash
        hash
      }
    } else {
      currentHashCode
    }
  }

  // Transform any Objects.checkFromIndex() OOB Exception; use common msg.
  private def validateFromToIndex(
      fromIndex: Int,
      toIndex: Int,
      length: Int
  ): Int = {
    try {
      Objects.checkFromToIndex(fromIndex, toIndex, length)
    } catch {
      case exc: IndexOutOfBoundsException =>
        throw new StringIndexOutOfBoundsException(exc.getMessage())
    }

    fromIndex
  }

  /* Preconditions:
   *   By convention, caller has validated arguments, but strangely.
   *   beginIndex is usually guaranteed to be within 'this' but there is no
   *   such guarantee here.
   *
   *   For details, see note above indexOfImpl(str, fromIndex, toIndex).
   */
  private def indexOfImpl(ch: Int, beginIndex: Int, endIndex: Int): Int = {
    if (coder == 0) {
      if (ch < 0 || ch > 0xff || beginIndex == endIndex) return -1
      val start = value.at(offset + beginIndex)
      val found = memchr(start, ch, (endIndex - beginIndex).toUInt)
      return if (found == null) -1 else beginIndex + (found - start).toInt
    }
    if (ch >= 0 && ch <= Character.MAX_VALUE) {
      var i = beginIndex
      while (i < endIndex) {
        if (unitAt(i) == ch) return i
        i += 1
      }
    } else if (ch > Character.MAX_VALUE && ch <= Character.MAX_CODE_POINT) {
      var i = beginIndex
      val hi = Character.highSurrogate(ch)
      val lo = Character.lowSurrogate(ch)
      while (i < endIndex - 1) {
        if (unitAt(i) == hi && unitAt(i + 1) == lo) return i
        i += 1
      }
    }

    -1
  }

  def indexOf(ch: Int): Int =
    indexOfImpl(ch, 0, count)

  def indexOf(ch: Int, fromIndex: Int): Int = {
    // per JVM, clamp fromIndex; do not throw when arg negative or too large.
    indexOfImpl(ch, Math.clamp(fromIndex, 0, count), count)
  }

  /** @since Java 21 */
  def indexOf(ch: Int, beginIndex: Int, endIndex: Int): Int = {
    validateFromToIndex(beginIndex, endIndex, count)
    indexOfImpl(ch, beginIndex, endIndex)
  }

  /* Preconditions:
   *   By convention, caller has validated index arguments so that:
   *     - beginIndex >= 0
   *     - beginIndex <= endIndex
   *     - endIndex <= this.count
   *
   *   Beware & handle an empty 'this' or an empty slice range!
   *   beginIndex is usually guaranteed to be a valid index for this.value
   *   but there is no such guarantee here.
   *
   *   Especially note that when (this.count == 0) indexOf(str, 0, 0)
   *   fulfills the preconditions but 'this(beginIndex)' will throw.
   */
  private def indexOfImpl(str: _String, beginIndex: Int, endIndex: Int): Int = {
    val n = str.count
    if (n == 0) return beginIndex
    if (n > endIndex - beginIndex) return -1
    if (n == 1) return indexOfImpl(str.unitAt(0), beginIndex, endIndex)
    if (coder == str.coder) {
      val start = value.at((offset + beginIndex) << coder)
      val limit = start + ((endIndex - beginIndex) << coder)
      val needle = str.value.at(str.offset << coder)
      var from = start
      while (from != limit) {
        val hit = MemmemImpl
          .memmem(from, (limit - from).toInt, needle, n << coder)
          .asInstanceOf[Ptr[scala.Byte]]
        if (hit == null) return -1
        val distance = (hit - start).toInt
        if (coder == 0 || (distance & 1) == 0)
          return beginIndex + (distance >> coder)
        from = hit + 1
      }
    } else {
      val first = str.unitAt(0).toInt
      val limit = endIndex - n + 1
      var i = indexOfImpl(first, beginIndex, limit)
      while (i >= 0) {
        if (sameRegion(i, str, 0, n)) return i
        i = indexOfImpl(first, i + 1, limit)
      }
    }
    -1
  }

  def indexOf(str: _String): Int =
    indexOfImpl(str, 0, count)

  def indexOf(str: String, fromIndex: Int): Int = {
    // per JVM, clamp fromIndex; do not throw when arg negative or too large.
    indexOfImpl(str, Math.clamp(fromIndex, 0, count), count)
  }

  /** @since Java 21 */
  def indexOf(str: _String, beginIndex: Int, endIndex: Int): Int = {
    validateFromToIndex(beginIndex, endIndex, count)
    indexOfImpl(str, beginIndex, endIndex)
  }

  // See https://github.com/scala-native/scala-native/issues/486
  def intern(): _String = this

  override def isEmpty(): scala.Boolean = count == 0

  def lastIndexOf(c: Int): Int =
    lastIndexOf(c, count - 1)

  def lastIndexOf(c: Int, _start: Int): Int = {
    var start = _start
    if (start >= 0) {
      if (start >= count) {
        start = count - 1
      }
      if (c >= 0 && c <= Character.MAX_VALUE) {
        var i = start
        while (i >= 0) {
          if (unitAt(i) == c) {
            return i
          } else {
            i -= 1
          }
        }
      } else if (c > Character.MAX_VALUE && c <= Character.MAX_CODE_POINT) {
        var i = start
        while (i >= 0) {
          val codePoint = codePointAt(i)
          if (codePoint == c) {
            return i
          } else if (codePoint >= Character.MIN_SUPPLEMENTARY_CODE_POINT) {
            i -= 1
          }

          i -= 1
        }
      }
    }
    -1
  }

  def lastIndexOf(string: String): Int =
    lastIndexOf(string, count)

  def lastIndexOf(subString: _String, _start: Int): Int = {
    var start = _start
    val subCount = subString.count
    if (subCount <= count && start >= 0) {
      if (subCount > 0) {
        if (start > count - subCount) {
          start = count - subCount
        }
        val first = subString.unitAt(0)
        var i = lastIndexOf(first, start)
        while (i >= 0) {
          if (sameRegion(i, subString, 0, subCount)) return i
          i = lastIndexOf(first, i - 1)
        }
        return -1
      }

      if (start < count) start else count
    } else {
      -1
    }
  }

  @inline def length(): Int = count

  private class _StringLineReader {
    var nextOrigin = 0
    val srcEnd = count

    def readLine(): _String = {
      if (nextOrigin >= srcEnd) {
        null
      } else {
        val origin = nextOrigin
        var cursor = origin

        while ((cursor < srcEnd) &&
            ((unitAt(cursor) != '\n') && unitAt(cursor) != '\r')) {
          cursor += 1
        }

        val nChars = cursor - origin

        if (cursor < srcEnd) {
          if (unitAt(cursor) == '\r')
            cursor += 1

          if ((cursor < srcEnd) && unitAt(cursor) == '\n')
            cursor += 1
        }

        nextOrigin = cursor

        substring(origin, origin + nChars)
      }
    }
  }

  /** @since JDK 11 */
  def lines(): jus.Stream[_String] = {
    val lineSrc = new _StringLineReader

    // "this.count" - high guess for maximum possible lines not an exact number
    val spliter =
      new java.util.Spliterators.AbstractSpliterator[_String](this.count, 0) {
        def tryAdvance(action: Consumer[_ >: _String]): scala.Boolean = {
          lineSrc.readLine() match {
            case null =>
              false

            case line =>
              action.accept(line)
              true
          }
        } // tryAdvance
      }

    jus.StreamSupport.stream(spliter, parallel = false)
  }

  /* Both regionMatches ported from:
   *   https://github.com/gwtproject/gwt/blob/master/
   *     user/super/com/google/gwt/emul/java/lang/String.java
   *
   * regionMatches(ignoreCase) modified to take advantage of Scala Native
   * capabilities.
   */
  def regionMatches(
      ignoreCase: scala.Boolean,
      toffset: Int,
      other: _String,
      ooffset: Int,
      len: Int
  ): scala.Boolean = {
    if (other == null) {
      throw new NullPointerException()
    } else if (toffset < 0 || ooffset < 0 || len > this.length() - toffset ||
        len > other.length() - ooffset) {
      false
    } else if (len <= 0) {
      true
    } else if (ignoreCase) {
      val left = this.substring(toffset, toffset + len)
      val right = other.substring(ooffset, ooffset + len)
      left.equalsIgnoreCase(right)
    } else {
      sameRegion(toffset, other, ooffset, len)
    }
  }

  @inline
  def regionMatches(
      toffset: Int,
      other: _String,
      ooffset: Int,
      len: Int
  ): scala.Boolean = {
    regionMatches(false, toffset, other, ooffset, len)
  }

  def repeat(count: Int): String = {
    if (count < 0) {
      throw new IllegalArgumentException
    } else if (thisString == "" || count == 0) {
      ""
    } else if (thisString.length > (Int.MaxValue / count)) {
      throw new OutOfMemoryError
    } else {
      val resultLength = thisString.length * count
      val out = new StringBuilder(resultLength)
      out.append(thisString)
      var remainingIters = 31 - Integer.numberOfLeadingZeros(count)
      while (remainingIters > 0) {
        out.append(out.toString)
        remainingIters -= 1
      }
      val outLength = out.length()
      val remaining = resultLength - outLength
      if (remaining <= outLength) {
        out.append(out.substring(0, remaining))
      }
      out.toString
    }
  }

  def replace(oldChar: Char, newChar: Char): _String = {
    var index = indexOf(oldChar, 0)
    if (index == -1) {
      this
    } else {
      val buffer = toCharArray()

      while ({
        buffer(index) = newChar
        index += 1
        index = indexOf(oldChar, index)
        index != -1
      }) ()

      new _String(0, count, buffer)
    }
  }

  def replace(target: CharSequence, replacement: CharSequence): _String = {
    if (target == null) {
      throw new NullPointerException("target should not be null")
    } else if (replacement == null) {
      throw new NullPointerException("replacement should not be null")
    } else {
      val ts = target.toString
      var index = indexOf(ts, 0)

      if (index == -1) return this

      val rs = replacement.toString

      if (ts.isEmpty()) {
        val buffer =
          new jl.StringBuilder(count + (rs.length() * (count + 1)))
        buffer.append(rs)

        var i = 0
        while (i < count) {
          buffer.append(unitAt(i))
          buffer.append(rs)
          i += 1
        }

        return buffer.toString
      }

      val buffer = new jl.StringBuilder(count + rs.length)
      val tl = target.length()
      var tail = 0
      while ({
        buffer.append(thisString, tail, index)
        buffer.append(rs)
        tail = index + tl
        index = indexOf(ts, tail)
        index != -1
      }) ()
      buffer.append(thisString, tail, count)

      buffer.toString
    }
  }

  def startsWith(prefix: _String, start: Int): scala.Boolean =
    regionMatches(false, start, prefix, 0, prefix.count)

  def startsWith(prefix: _String): scala.Boolean =
    regionMatches(false, 0, prefix, 0, prefix.count)

  def substring(start: Int): _String =
    if (start == 0) {
      this
    } else if (0 <= start && start <= count) {
      new _String(offset + start, count - start, value, coder)
    } else {
      throw new StringIndexOutOfBoundsException(start)
    }

  def substring(start: Int, end: Int): _String =
    if (start == 0 && end == count) {
      this
    } else {
      if (start < 0) {
        throw new StringIndexOutOfBoundsException(start)
      } else if (start > end) {
        throw new StringIndexOutOfBoundsException(end - start)
      } else if (end > count) {
        throw new StringIndexOutOfBoundsException(end)
      }

      new _String(offset + start, end - start, value, coder)
    }

  def toCharArray(): Array[Char] = {
    val buffer = new Array[Char](count)
    getChars(0, count, buffer, 0)
    buffer
  }

  /* Ported from Scala.js, commit: ac38a148, dated: 2020-09-25
   *
   * The overloads without an explicit locale use the default locale, which is
   * the root locale by specification. They are implemented by direct
   * delegation to ECMAScript's `toLowerCase()` and `toUpperCase()`, which are
   * specified as locale-insensitive, therefore equivalent to the root locale.
   *
   * It turns out virtually every locale behaves in the same way as the root
   * locale for default case algorithms. Only Lithuanian (lt), Turkish (tr)
   * and Azeri (az) have different behaviors.
   *
   * The overloads with a `Locale` specifically test for those three languages
   * and delegate to dedicated methods to handle them. Those methods start by
   * handling their respective special cases, then delegate to the locale-
   * insensitive version. The special cases are specified in the Unicode
   * reference file at
   *
   *   https://unicode.org/Public/13.0.0/ucd/SpecialCasing.txt
   *
   * That file first contains a bunch of locale-insensitive special cases,
   * which we do not need to handle. Only the last two sections about locale-
   * sensitive special-cases are important for us.
   *
   * Some of the rules are further context-sensitive, using predicates that are
   * defined in Section 3.13 "Default Case Algorithms" of the Unicode Standard,
   * available at
   *
   *   http://www.unicode.org/versions/Unicode13.0.0/
   *
   * We based the implementations on Unicode 13.0.0. It is worth noting that
   * there has been no non-comment changes in the SpecialCasing.txt file
   * between Unicode 4.1.0 and 13.0.0 (perhaps even earlier; the version 4.1.0
   * is the earliest that is easily accessible).
   */
  def toLowerCase(locale: Locale): String = {
    locale.getLanguage() match {
      case "lt"        => toLowerCaseLithuanian()
      case "tr" | "az" => toLowerCaseTurkishAndAzeri()
      case _           => toLowerCase()
    }
  }

  private def toLowerCaseLithuanian(): String = {
    /* Relevant excerpt from SpecialCasing.txt
     *
     * # Lithuanian
     *
     * # Lithuanian retains the dot in a lowercase i when followed by accents.
     *
     * [...]
     *
     * # Introduce an explicit dot above when lowercasing capital I's and J's
     * # whenever there are more accents above.
     * # (of the accents used in Lithuanian: grave, acute, tilde above, and ogonek)
     *
     * 0049; 0069 0307; 0049; 0049; lt More_Above; # LATIN CAPITAL LETTER I
     * 004A; 006A 0307; 004A; 004A; lt More_Above; # LATIN CAPITAL LETTER J
     * 012E; 012F 0307; 012E; 012E; lt More_Above; # LATIN CAPITAL LETTER I WITH OGONEK
     * 00CC; 0069 0307 0300; 00CC; 00CC; lt; # LATIN CAPITAL LETTER I WITH GRAVE
     * 00CD; 0069 0307 0301; 00CD; 00CD; lt; # LATIN CAPITAL LETTER I WITH ACUTE
     * 0128; 0069 0307 0303; 0128; 0128; lt; # LATIN CAPITAL LETTER I WITH TILDE
     */

    /* Tests whether we are in an `More_Above` context.
     * From Table 3.17 in the Unicode standard:
     * - Description: C is followed by a character of combining class
     *   230 (Above) with no intervening character of combining class 0 or
     *   230 (Above).
     * - Regex, after C: [^\p{ccc=230}\p{ccc=0}]*[\p{ccc=230}]
     */
    def moreAbove(i: Int): scala.Boolean = {
      import Character._
      val len = length()

      @tailrec def loop(j: Int): scala.Boolean = {
        if (j == len) {
          false
        } else {
          val cp = this.codePointAt(j)
          combiningClassNoneOrAboveOrOther(cp) match {
            case CombiningClassIsNone  => false
            case CombiningClassIsAbove => true
            case _                     => loop(j + Character.charCount(cp))
          }
        }
      }

      loop(i + 1)
    }
    val preprocessed = replaceCharsAtIndex { i =>
      def ifMoreAboveOrNull(v: String) = if (moreAbove(i)) v else null
      (this.charAt(i): @switch) match {
        case '\u0049' => ifMoreAboveOrNull("\u0069\u0307")
        case '\u004A' => ifMoreAboveOrNull("\u006A\u0307")
        case '\u012E' => ifMoreAboveOrNull("\u012F\u0307")
        case '\u00CC' => "\u0069\u0307\u0300"
        case '\u00CD' => "\u0069\u0307\u0301"
        case '\u0128' => "\u0069\u0307\u0303"
        case _        => null
      }
    }

    preprocessed.toLowerCase()
  }

  private def toLowerCaseTurkishAndAzeri(): String = {
    /* Relevant excerpt from SpecialCasing.txt
     *
     * # Turkish and Azeri
     *
     * # I and i-dotless; I-dot and i are case pairs in Turkish and Azeri
     * # The following rules handle those cases.
     *
     * 0130; 0069; 0130; 0130; tr; # LATIN CAPITAL LETTER I WITH DOT ABOVE
     * 0130; 0069; 0130; 0130; az; # LATIN CAPITAL LETTER I WITH DOT ABOVE
     *
     * # When lowercasing, remove dot_above in the sequence I + dot_above, which will turn into i.
     * # This matches the behavior of the canonically equivalent I-dot_above
     *
     * 0307; ; 0307; 0307; tr After_I; # COMBINING DOT ABOVE
     * 0307; ; 0307; 0307; az After_I; # COMBINING DOT ABOVE
     *
     * # When lowercasing, unless an I is before a dot_above, it turns into a dotless i.
     *
     * 0049; 0131; 0049; 0049; tr Not_Before_Dot; # LATIN CAPITAL LETTER I
     * 0049; 0131; 0049; 0049; az Not_Before_Dot; # LATIN CAPITAL LETTER I
     */

    /* Tests whether we are in an `After_I` context.
     * From Table 3.17 in the Unicode standard:
     * - Description: There is an uppercase I before C, and there is no
     *   intervening combining character class 230 (Above) or 0.
     * - Regex, before C: [I]([^\p{ccc=230}\p{ccc=0}])*
     */
    def afterI(i: Int): scala.Boolean = {
      val j = skipCharsWithCombiningClassOtherThanNoneOrAboveBackwards(i)
      j > 0 && charAt(j - 1) == 'I'
    }

    /* Tests whether we are in an `Before_Dot` context.
     * From Table 3.17 in the Unicode standard:
     * - Description: C is followed by combining dot above (U+0307). Any
     *   sequence of characters with a combining class that is neither 0 nor
     *   230 may intervene between the current character and the combining dot
     *   above.
     * - Regex, after C: ([^\p{ccc=230}\p{ccc=0}])*[\u0307]
     */
    def beforeDot(i: Int): scala.Boolean = {
      val j = skipCharsWithCombiningClassOtherThanNoneOrAboveForwards(i + 1)
      j != length() && charAt(j) == '\u0307'
    }

    val preprocessed = replaceCharsAtIndex { i =>
      (this.charAt(i): @switch) match {
        case '\u0130' => "\u0069"
        case '\u0307' => if (afterI(i)) "" else null
        case '\u0049' => if (!beforeDot(i)) "\u0131" else null
        case _        => null
      }
    }

    preprocessed.toLowerCase()
  }

  def toLowerCase(): _String = {
    replaceCharsAtIndex { i =>
      /* Tests whether we are in an `Final_Sigma` context.
       * From Table 3.17 in the Unicode standard:
       * - Description: C is preceded by a sequence consisting of a cased letter and then zero or more case-ignorable characters,
       *     and C is not followed by a sequence consisting of zero or more case-ignorable characters and then a cased letter.
       * - Regex:
       *     before C: \p{cased}(\p{case-ignorable})*
       *     after C:  !((\p{case-ignorable})*\p{cased})
       */
      def isFinalSigma(idx: Int): scala.Boolean = {
        import Character._

        val hasCasedBefore = {
          val j = skipCaseIgnorableCharsBackwards(idx)
          j > 0 && isCased(this.codePointBefore(j))
        }

        val hasCasedAfter = {
          val j = skipCaseIgnorableCharsForwards(idx + 1)
          j < length() && isCased(charAt(j))
        }

        hasCasedBefore && !hasCasedAfter
      }

      /* Relevant excerpt from SpecialCasing.txt
       * # Preserve canonical equivalence for I with dot. Turkic is handled below.
       *
       * 0130; 0069 0307; 0130; 0130; # LATIN CAPITAL LETTER I WITH DOT ABOVE
       * ...
       * # Special case for final form of sigma
       *
       * 03A3; 03C2; 03A3; 03A3; Final_Sigma; # GREEK CAPITAL LETTER SIGMA
       *
       * # Note: the following cases for non-final are already in the UnicodeData.txt file.
       *
       * # 03A3; 03C3; 03A3; 03A3; # GREEK CAPITAL LETTER SIGMA
       * # 03C3; 03C3; 03A3; 03A3; # GREEK SMALL LETTER SIGMA
       * # 03C2; 03C2; 03A3; 03A3; # GREEK SMALL LETTER FINAL SIGMA
       *
       * # Note: the following cases are not included, since they would case-fold in lowercasing
       *
       * # 03C3; 03C2; 03A3; 03A3; Final_Sigma; # GREEK SMALL LETTER SIGMA
       * # 03C2; 03C3; 03A3; 03A3; Not_Final_Sigma; # GREEK SMALL LETTER FINAL SIGMA
       */
      (charAt(i): @switch) match {
        case '\u03A3' if isFinalSigma(i) => "\u03C2"
        case '\u0130'                    => "\u0069\u0307"
        case _                           => null
      }
    }.asInstanceOf[_String]
      .toCase(Character.toLowerCase)
  }

  override def toString(): String = this

  // Ported from Scala.js, commit: ac38a148, dated: 2020-09-25
  def toUpperCase(locale: Locale): String = {
    locale.getLanguage() match {
      case "lt"        => toUpperCaseLithuanian()
      case "tr" | "az" => toUpperCaseTurkishAndAzeri()
      case _           => toUpperCase()
    }
  }

  private def toUpperCaseLithuanian(): String = {
    /* Relevant excerpt from SpecialCasing.txt
     *
     * # Lithuanian
     *
     * # Lithuanian retains the dot in a lowercase i when followed by accents.
     *
     * # Remove DOT ABOVE after "i" with upper or titlecase
     *
     * 0307; 0307; ; ; lt After_Soft_Dotted; # COMBINING DOT ABOVE
     */

    /* Tests whether we are in an `After_Soft_Dotted` context.
     * From Table 3.17 in the Unicode standard:
     * - Description: There is a Soft_Dotted character before C, with no
     *   intervening character of combining class 0 or 230 (Above).
     * - Regex, before C: [\p{Soft_Dotted}]([^\p{ccc=230} \p{ccc=0}])*
     *
     * According to https://unicode.org/Public/13.0.0/ucd/PropList.txt, there
     * are 44 code points with the Soft_Dotted property. However,
     * experimentation on the JVM reveals that the JDK (8 and 14 were tested)
     * only recognizes 8 code points when deciding whether to remove the 0x0307
     * code points. The following script reproduces the list:

for (cp <- 0 to Character.MAX_CODE_POINT) {
  val input = new String(Array(cp, 0x0307, 0x0301), 0, 3)
  val output = input.toUpperCase(new java.util.Locale("lt"))
  if (!output.contains('\u0307'))
    println(cp.toHexString)
}

     */
    def afterSoftDotted(i: Int): scala.Boolean = {
      val j = skipCharsWithCombiningClassOtherThanNoneOrAboveBackwards(i)
      j > 0 && (codePointBefore(j) match {
        case 0x0069 | 0x006a | 0x012f | 0x0268 | 0x0456 | 0x0458 | 0x1e2d |
            0x1ecb =>
          true
        case _ => false
      })
    }

    val preprocessed = replaceCharsAtIndex { i =>
      (this.charAt(i): @switch) match {
        case '\u0307' if afterSoftDotted(i) => ""
        case _                              => null
      }
    }

    preprocessed.toUpperCase()
  }

  private def toUpperCaseTurkishAndAzeri(): String = {
    /* Relevant excerpt from SpecialCasing.txt
     *
     * # Turkish and Azeri
     *
     * # When uppercasing, i turns into a dotted capital I
     *
     * 0069; 0069; 0130; 0130; tr; # LATIN SMALL LETTER I
     * 0069; 0069; 0130; 0130; az; # LATIN SMALL LETTER I
     */

    val preprocessed = replaceCharsAtIndex { i =>
      (this.charAt(i): @switch) match {
        case '\u0069' => "\u0130"
        case _        => null
      }
    }

    preprocessed.toUpperCase()
  }

  def toUpperCase(): _String = {
    replaceCharsAtIndex { i =>
      val c = this.charAt(i)
      if (c < 0x80) null // fast-forward ASCII characters
      else StringSpecialCasing.toUpperCase.get(c)
    }.asInstanceOf[_String]
      .toCase(Character.toUpperCase)
  }

  private def toCase(convert: Int => Int): _String = {
    if (count == 0) return this
    val buf = new jl.StringBuilder(count)
    var i = 0
    while (i < count) {
      val high = unitAt(i)
      i += 1
      if (Character.isHighSurrogate(high)) {
        if (i < count) {
          val low = unitAt(i)
          i += 1
          if (Character.isLowSurrogate(low)) {
            val cp = Character.toCodePoint(high, low)
            val cased = convert(cp)
            buf.append(Character.toChars(cased))
          } else {
            buf.append(convert(high).toChar)
            buf.append(convert(low).toChar)
          }
        } else {
          // one high surrogate
          buf.append(convert(high).toChar)
        }
      } else {
        // normal case
        buf.append(convert(high).toChar)
      }
    }
    buf.toString
  }

  /** Replaces special characters in this string (possibly in special contexts)
   *  by dedicated strings.
   *
   *  This method encodes the general pattern of
   *
   *    - `toLowerCaseLithuanian()`
   *    - `toLowerCaseTurkishAndAzeri()`
   *    - `toUpperCaseLithuanian()`
   *    - `toUpperCaseTurkishAndAzeri()`
   *
   *  @param replacementAtIndex
   *    A function from index to `String | Null`, which should return a special
   *    replacement string for the character at the given index, or `null` if
   *    the character at the given index is not special.
   */
  @inline
  private def replaceCharsAtIndex(replacementAtIndex: Int => String): String = {
    var prep: java.lang.StringBuilder = null
    val len = this.length()
    var i = 0
    var startOfSegment = 0

    while (i != len) {
      val replacement = replacementAtIndex(i)
      if (replacement != null) {
        if (prep == null) {
          prep = new jl.StringBuilder(len * 2)
        }
        prep.append(this.substring(startOfSegment, i))
        prep.append(replacement)
        startOfSegment = i + 1
      }
      i += 1
    }

    if (startOfSegment == 0)
      this // opt: no character needed replacing, directly return the original string
    else
      prep.append(this.substring(startOfSegment, i)).toString
  }

  private def skipConditionalCharsForwards(
      i: Int
  )(shouldSkip: Int => scala.Boolean): Int = {
    // scalastyle:off return
    val len = length()
    var j = i
    while (j != len) {
      val cp = this.codePointAt(j)
      if (!shouldSkip(cp))
        return j
      j += Character.charCount(cp)
    }
    j
    // scalastyle:on return
  }

  private def skipConditionalCharsBackwards(
      i: Int
  )(shouldSkip: Int => scala.Boolean): Int = {
    // scalastyle:off return
    var j = i
    while (j > 0) {
      val cp = this.codePointBefore(j)
      if (!shouldSkip(cp))
        return j
      j -= Character.charCount(cp)
    }
    0
    // scalastyle:on return
  }

  private def skipCharsWithCombiningClassOtherThanNoneOrAboveForwards(
      i: Int
  ): Int = {
    skipConditionalCharsForwards(i) { cp =>
      import Character._
      combiningClassNoneOrAboveOrOther(cp) == CombiningClassIsOther
    }
  }

  private def skipCharsWithCombiningClassOtherThanNoneOrAboveBackwards(
      i: Int
  ): Int = {
    skipConditionalCharsBackwards(i) { cp =>
      import Character._
      combiningClassNoneOrAboveOrOther(cp) == CombiningClassIsOther
    }
  }

  private def skipCaseIgnorableCharsForwards(i: Int): Int = {
    skipConditionalCharsForwards(i) { cp =>
      import Character._
      isCaseIgnorable(cp)
    }
  }

  private def skipCaseIgnorableCharsBackwards(i: Int): Int = {
    skipConditionalCharsBackwards(i) { cp =>
      import Character._
      isCaseIgnorable(cp)
    }
  }

  def trim(): _String = {
    var start = 0
    val last = count - 1
    var end = last

    while ((start <= end) && (unitAt(start) <= ' ')) {
      start += 1
    }

    while ((end >= start) && (unitAt(end) <= ' ')) {
      end -= 1
    }

    if (start == 0 && end == last) {
      this
    } else {
      substring(start, end + 1)
    }
  }

  def contentEquals(sb: StringBuffer): scala.Boolean =
    this.equals(sb.toString())

  def contentEquals(cs: CharSequence): scala.Boolean =
    this.equals(cs.toString())

  def matches(expr: _String): scala.Boolean =
    Pattern.matches(expr, this)

  def replaceAll(expr: _String, substitute: _String): _String =
    Pattern.compile(expr).matcher(this).replaceAll(substitute)

  def replaceFirst(expr: _String, substitute: _String): _String =
    Pattern.compile(expr).matcher(this).replaceFirst(substitute)

  def fastSplit(ch: Char, max: Int): Array[String] = {
    var separatorCount = 0
    var begin = 0
    var end = 0
    while (separatorCount + 1 != max && {
          end = indexOf(ch, begin); end != -1
        }) {
      separatorCount += 1
      begin = end + 1
    }
    val lastPartEnd = if (max == 0 && begin == count) {
      if (separatorCount == count) {
        return Array.empty[String]
      }
      while ({
        begin -= 1
        charAt(begin - 1) == ch
      }) ()
      separatorCount -= count - begin
      begin
    } else {
      count
    }

    val result = new Array[String](separatorCount + 1)
    begin = 0
    var i = 0
    while (i < separatorCount) {
      end = indexOf(ch, begin)
      result(i) = substring(begin, end);
      begin = end + 1
      i += 1
    }
    result(separatorCount) = substring(begin, lastPartEnd)
    result
  }

  private final val REGEX_METACHARACTERS = ".$()[{^?*+\\"
  @inline private def isRegexMeta(c: Char) =
    REGEX_METACHARACTERS.indexOf(c) >= 0

  def split(expr: _String): Array[String] =
    split(expr, 0)

  def split(expr: _String, max: Int): Array[String] =
    if (isEmpty()) {
      Array("")
    } else {
      expr.length() match {
        case 1 if !isRegexMeta(expr.charAt(0)) => fastSplit(expr.charAt(0), max)
        case 2 if expr.charAt(0) == '\\' && isRegexMeta(expr.charAt(1)) =>
          fastSplit(expr.charAt(1), max)
        case _ => Pattern.compile(expr).split(this, max)
      }
    }

  def subSequence(start: Int, end: Int): CharSequence =
    substring(start, end)

  def codePointAt(index: Int): Int =
    if (index < 0 || index >= count) {
      throw new StringIndexOutOfBoundsException()
    } else {
      Character.codePointAt(this, index)
    }

  def codePointBefore(index: Int): Int =
    if (index < 1 || index > count) {
      throw new StringIndexOutOfBoundsException()
    } else {
      Character.codePointBefore(this, index)
    }

  def codePointCount(beginIndex: Int, endIndex: Int): Int =
    if (beginIndex < 0 || endIndex > count || beginIndex > endIndex) {
      throw new StringIndexOutOfBoundsException()
    } else {
      var n = endIndex - beginIndex
      if (coder != 0) {
        var i = beginIndex
        while (i < endIndex - 1) {
          if (Character.isSurrogatePair(unitAt(i), unitAt(i + 1))) {
            n -= 1
            i += 1
          }
          i += 1
        }
      }
      n
    }

  def contains(cs: CharSequence): scala.Boolean =
    indexOf(cs.toString) >= 0

  def offsetByCodePoints(index: Int, codePointOffset: Int): Int = {
    if (index < 0 || index > count || codePointOffset < -index ||
        codePointOffset > count - index)
      throw new StringIndexOutOfBoundsException()
    if (coder == 0) return index + codePointOffset
    var i = index
    var remaining = codePointOffset
    while (remaining > 0 && i < count) {
      i += Character.charCount(codePointAt(i))
      remaining -= 1
    }
    while (remaining < 0 && i > 0) {
      i -= Character.charCount(codePointBefore(i))
      remaining += 1
    }
    if (remaining != 0) throw new StringIndexOutOfBoundsException()
    i
  }

  def stripLeading(): String = {
    val len = length()
    var idx = 0
    while (idx < len && Character.isWhitespace(charAt(idx)))
      idx += 1
    substring(idx)
  }

  def stripTrailing(): String = {
    val len = length()
    var idx = len - 1
    while (idx >= 0 && Character.isWhitespace(charAt(idx)))
      idx -= 1
    substring(0, idx + 1)
  }

  def strip(): String = {
    val len = length()
    var leading = 0
    while (leading < len && Character.isWhitespace(charAt(leading)))
      leading += 1
    if (leading == len) {
      ""
    } else {
      var trailing = len
      while (Character.isWhitespace(charAt(trailing - 1)))
        trailing -= 1
      if (leading == 0 && trailing == len) thisString
      else substring(leading, trailing)
    }
  }

  def isBlank(): scala.Boolean = {
    val len = length()
    var start = 0
    while (start != len && Character.isWhitespace(charAt(start)))
      start += 1
    start == len
  }

  private def splitLines(): java.util.LinkedList[String] = {
    // Scala.js uses js.Array here
    val xs = new java.util.LinkedList[String]()
    val len = length()
    var idx = 0
    var last = 0

    while (idx < len) {
      val c = charAt(idx)
      if (c == '\n' || c == '\r') {
        xs.add(substring(last, idx))
        if (c == '\r' && idx + 1 < len && charAt(idx + 1) == '\n')
          idx += 1
        last = idx + 1
      }
      idx += 1
    }
    // make sure we add the last segment, but not the last new line
    if (last != len)
      xs.add(substring(last))
    xs
  }

  def indent(n: Int): String = {

    def forEachLn(f: String => String): String = {
      val out = new StringBuilder("")
      val xs = splitLines()
      var line: String = null
      while ({
        line = xs.poll()
        line != null
      }) {
        out.append(f(line))
        out.append("\n")
      }
      out.toString()
    }

    if (n < 0) {
      forEachLn { l =>
        // n is negative here
        var idx = 0
        val lim = if (l.length() <= -n) l.length() else -n
        while (idx < lim && Character.isWhitespace(l.charAt(idx)))
          idx += 1
        l.substring(idx)
      }
    } else {
      val padding = " ".asInstanceOf[_String].repeat(n)
      forEachLn(padding + _)
    }
  }

  def stripIndent(): String = {
    if (isEmpty()) {
      ""
    } else {
      import Character.{isWhitespace => isWS}
      // splitLines discards the last NL if it's empty so we identify it here first
      val trailingNL = charAt(length() - 1) match {
        // this also covers the \r\n case via the last \n
        case '\r' | '\n' => true
        case _           => false
      }

      var minLeading = Int.MaxValue
      val xs = splitLines()
      val xi = xs.listIterator(0)
      while (xi.hasNext()) {
        val l = xi.next()
        // count the last line even if blank
        if (!xi.hasNext() || !l.asInstanceOf[_String].isBlank()) {
          var idx = 0
          while (idx < l.length() && isWS(l.charAt(idx)))
            idx += 1
          if (idx < minLeading)
            minLeading = idx
        }
      }
      // if trailingNL, then the last line is zero width
      if (trailingNL || minLeading == Int.MaxValue)
        minLeading = 0

      val out = new StringBuilder()
      var line: String = null
      while ({
        line = xs.poll()
        line != null
      }) {
        if (!line.asInstanceOf[_String].isBlank()) {
          // we strip the computed leading WS and also any *trailing* WS
          out.append(
            line.substring(minLeading).asInstanceOf[_String].stripTrailing()
          )
        }
        // different from indent, we don't add an LF at the end unless there's already one
        if (xs.peek() != null)
          out.append("\n")
      }
      if (trailingNL)
        out.append("\n")
      out.toString
    }
  }

  def translateEscapes(): String = {
    def isOctalDigit(c: Char): scala.Boolean = c >= '0' && c <= '7'
    def isValidIndex(n: Int): scala.Boolean = n < length()
    var i = 0
    val result = new StringBuilder()
    while (i < length()) {
      if (charAt(i) == '\\') {
        if (isValidIndex(i + 1)) {
          charAt(i + 1) match {
            // <line-terminator>, so CR(\r), LF(\n), or CRLF(\r\n)
            case '\r' if isValidIndex(i + 2) && charAt(i + 2) == '\n' =>
              i += 1 // skip \r and \n and discard, so 2+1 chars
            case '\r' | '\n' => // skip and discard
            // normal one char escapes
            case 'b'  => result.append("\b")
            case 't'  => result.append("\t")
            case 'n'  => result.append("\n")
            case 'f'  => result.append("\f")
            case 'r'  => result.append("\r")
            case 's'  => result.append(" ")
            case '"'  => result.append("\"")
            case '\'' => result.append("\'")
            case '\\' => result.append("\\")

            // we're parsing octal now, as per JLS-3, we got three cases:
            // 1) [0-3][0-7][0-7]
            case a @ ('0' | '1' | '2' | '3')
                if isValidIndex(i + 3) && isOctalDigit(
                  charAt(i + 2)
                ) && isOctalDigit(charAt(i + 3)) =>
              val codePoint =
                ((a - '0') * 64) + ((charAt(i + 2) - '0') * 8) + (charAt(
                  i + 3
                ) - '0')
              result.append(codePoint.toChar)
              i += 2 // skip two other numbers, so 2+2 chars
            // 2) [0-7][0-7]
            case a
                if isOctalDigit(a) && isValidIndex(i + 2) && isOctalDigit(
                  charAt(i + 2)
                ) =>
              val codePoint = ((a - '0') * 8) + (charAt(i + 2) - '0')
              result.append(codePoint.toChar)
              i += 1 // skip one other number, so 2+1 chars
            // 3) [0-7]
            case a if isOctalDigit(a) =>
              val codePoint = a - '0'
              result.append(codePoint.toChar)
            // bad escape otherwise, this catches everything else including the Unicode ones
            case bad =>
              throw new IllegalArgumentException(
                "Illegal escape: `\\" + bad + "`"
              )
          }
          // skip ahead 2 chars (\ and the escape char) at minimum, cases above can add more if needed
          i += 2
        } else {
          throw new IllegalArgumentException(
            "Illegal escape: `\\(end-of-string)`"
          )
        }
      } else {
        result.append(charAt(i))
        i += 1
      }
    }
    result.toString()
  }

  /** @since Java 12 */
  def transform[R](f: java.util.function.Function[_ >: String, _ <: R]): R =
    f.apply(thisString)
}

object _String {
  private def allocateBytes(n: Int, coder: scala.Byte): Array[scala.Byte] = {
    if (n < 0 || n > (Int.MaxValue >> coder)) throw new OutOfMemoryError()
    new Array[scala.Byte](n << coder)
  }

  @inline private def putWide(
      bytes: Array[scala.Byte],
      index: Int,
      ch: Char
  ): Unit = {
    val at = index << 1
    bytes(at) = ch.toByte
    bytes(at + 1) = (ch >> 8).toByte
  }

  private def isAscii(
      bytes: Array[scala.Byte],
      start: Int,
      n: Int
  ): scala.Boolean = {
    if (n == 0) return true
    val src = bytes.at(start)
    var i = 0
    if (n >= 16) {
      // Peel bytes to a naturally aligned address before the machine-word loads.
      val prefix = (-src.toLong & 7L).toInt
      while (i < prefix) {
        if (src(i) < 0) return false
        i += 1
      }
      val array = bytes.asInstanceOf[ByteArray]
      while (i <= n - 8) {
        val word = Intrinsics.loadLong(array.atRawUnsafe(start + i))
        if ((word & 0x8080808080808080L) != 0L) return false
        i += 8
      }
    }
    while (i < n) {
      if (src(i) < 0) return false
      i += 1
    }
    true
  }

  final def CASE_INSENSITIVE_ORDER: Comparator[_String] =
    CaseInsensitiveComparator

  private object CaseInsensitiveComparator
      extends Comparator[_String]
      with Serializable {
    def compare(o1: _String, o2: _String): Int =
      o1.compareToIgnoreCase(o2)
  }

  private object Latin1 {
    val bytes = new Array[scala.Byte](256)
    locally {
      var i = 0
      while (i < bytes.length) {
        bytes(i) = i.toByte
        i += 1
      }
    }
  }

  def copyValueOf(data: Array[Char], start: Int, length: Int): _String =
    new _String(data, start, length)

  def copyValueOf(data: Array[Char]): _String =
    new _String(data, 0, data.length)

  def format(fmt: _String, args: Array[AnyRef]): _String =
    new Formatter().format(fmt, args).toString

  def format(loc: Locale, fmt: _String, args: Array[AnyRef]): _String =
    new Formatter(loc).format(fmt, args).toString()

  def join(delimiter: CharSequence, elements: Array[CharSequence]): String = {
    val sj = new StringJoiner(delimiter)

    for (j <- 0 until elements.length)
      sj.add(elements(j))

    sj.toString()
  }

  def join(
      delimiter: CharSequence,
      elements: Iterable[CharSequence]
  ): String = {
    elements.scalaOps
      .foldLeft(new StringJoiner(delimiter))((j, e) => j.add(e))
      .toString()
  }

  def valueOf(data: Array[Char]): _String = new _String(data)

  def valueOf(data: Array[Char], start: Int, length: Int): _String =
    new _String(data, start, length)

  def valueOf(value: Char): _String = {
    val s =
      if (value <= 0xff) new _String(value.toInt, 1, Latin1.bytes, 0.toByte)
      else new _String(0, 1, Array(value))
    s.cachedHashCode = value
    s
  }

  def valueOf(value: scala.Double): _String = Double.toString(value)

  def valueOf(value: scala.Float): _String = Float.toString(value)

  def valueOf(value: scala.Int): _String = Integer.toString(value)

  def valueOf(value: scala.Long): _String = Long.toString(value)

  def valueOf(value: scala.Boolean): _String = Boolean.toString(value)

  def valueOf(value: AnyRef): _String =
    if (value != null) value.toString else "null"

  import scala.language.implicitConversions
  @inline private[lang] implicit def _string2string(s: _String): String =
    s.asInstanceOf[String]
  @inline private[lang] implicit def string2_string(s: String): _String =
    s.asInstanceOf[_String]
}
