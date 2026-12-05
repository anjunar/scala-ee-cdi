package cdi.apilisting

import java.io.File
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}

import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters.*
import scala.quoted.*
import scala.tasty.inspector.*

/** The public API of the published library modules as text (architecture document 18.8, phase C5 M7): every
  * public class, trait, object and enum with its parents and annotations, and every public member with its signature,
  * read from the modules' TASTy files. The listing `<module>/api.txt` records the frozen API; `check` compares the
  * build's API with it and fails on a difference, `write` records a deliberate change.
  *
  * Not listed: private and package-private definitions, members the compiler synthesises (those of case classes and
  * enums), the code Scala EE Reflection generates, and method bodies. A default argument is listed with its expression.
  */
object Main:

  private val Modules = Seq("scala-ee-annotation", "scala-ee-cdi-api", "scala-ee-cdi-testkit")

  def main(args: Array[String]): Unit =
    val mode = args.headOption.getOrElse("check")
    if mode != "check" && mode != "write" then sys.error("usage: check | write")
    val base      = findBase(Paths.get("").toAbsolutePath)
    val classPath = System.getProperty("java.class.path").split(File.pathSeparator).toList.filter(_.nonEmpty)
    var failed    = false
    for module <- Modules do
      val jar   = artifact(module, classPath)
      val lines = listing(jar, classPath.filterNot(_ == jar))
      val file  = base.resolve(module).resolve("api.txt")
      if mode == "write" then
        Files.write(file, (header(module) ++ lines).mkString("", "\n", "\n").getBytes(UTF_8))
        println(module + ": " + lines.size + " lines written to " + base.relativize(file))
      else
        val recorded =
          if Files.exists(file) then
            Files.readAllLines(file, UTF_8).asScala.toList.map(_.stripSuffix("\r")).filterNot(l => l.startsWith("#") || l.isEmpty)
          else Nil
        if recorded == lines then println(module + ": " + lines.size + " lines as recorded")
        else
          failed = true
          println(module + ": the public API differs from " + base.relativize(file) + " (- recorded, + built):")
          recorded.diff(lines).foreach(l => println("  - " + l))
          lines.diff(recorded).foreach(l => println("  + " + l))
    if failed then
      println("A deliberate change of the API is recorded with: sbt \"apiListing/run write\"")
      sys.exit(1)

  private def header(module: String): Seq[String] = Seq(
    "# The public API of " + module + " (architecture document 18.8, phase C5 M7), written by tools/api-listing.",
    "# A change of this file is a change of the API: record it with sbt \"apiListing/run write\" and say why.",
    ""
  )

  /** The repository: the nearest directory upwards that holds `build.sbt` and the API module. */
  private def findBase(from: Path): Path =
    Iterator
      .iterate(from)(_.getParent)
      .takeWhile(_ != null)
      .find(d => Files.exists(d.resolve("build.sbt")) && Files.isDirectory(d.resolve("scala-ee-cdi-api")))
      .getOrElse(sys.error("not inside the repository: " + from))

  /** The module's jar on this program's class path (sbt 2 exports jars). */
  private def artifact(module: String, classPath: List[String]): String =
    classPath
      .find { p =>
        val n = Paths.get(p).getFileName.toString
        n.startsWith(module + "_3") && n.endsWith(".jar") && !n.contains("-sources") && !n.contains("-javadoc") && !n.contains("-tests")
      }
      .getOrElse(sys.error("no jar of " + module + " on the class path"))

  /** The listing of the module in `jar`. Its TASTy files are read from a copy outside the jar: the jar also holds the
    * classes Scala EE Reflection generates, which have no TASTy, and the inspector refuses a jar with such classes.
    */
  private def listing(jar: String, dependencies: List[String]): List[String] =
    val dir   = Files.createTempDirectory("api-listing")
    val files = ArrayBuffer.empty[String]
    val zip   = new java.util.zip.ZipFile(jar)
    try
      for e <- zip.entries().asScala if e.getName.endsWith(".tasty") && !e.getName.startsWith("com/anjunar/scalaee/reflection/") do
        val target = dir.resolve(e.getName)
        Files.createDirectories(target.getParent)
        val in = zip.getInputStream(e)
        try Files.copy(in, target)
        finally in.close()
        files += target.toString
    finally zip.close()
    val out = ArrayBuffer.empty[(String, List[String])]
    val inspector = new Inspector:
      def inspect(using Quotes)(tastys: List[Tasty[quotes.type]]): Unit =
        val r = Render(using quotes)
        out ++= r.entries(tastys.map(_.ast.asInstanceOf[r.q.reflect.Tree]))
    if !TastyInspector.inspectAllTastyFiles(files.toList, Nil, jar :: dependencies)(inspector) then sys.error("cannot read " + jar)
    out.sortBy(_._1).toList.flatMap(_._2)

/** Renders the public definitions of TASTy trees: one entry per class, its header line and its members, sorted. */
private final class Render(using val q: Quotes):
  import q.reflect.*

  def entries(trees: List[Tree]): List[(String, List[String])] =
    val classes = ArrayBuffer.empty[ClassDef]
    def collect(stats: List[Tree]): Unit = stats.foreach {
      case p: PackageClause => collect(p.stats)
      case c: ClassDef if listed(c.symbol) =>
        classes += c
        collect(c.body)
      case _ => ()
    }
    collect(trees)
    classes.toList.map(c => (name(c.symbol), classHeader(c) :: members(c).map("  " + _).sorted))

  private def listed(s: Symbol): Boolean =
    val f = s.flags
    !f.is(Flags.Private) && !f.is(Flags.PrivateLocal) && !f.is(Flags.Local) && !f.is(Flags.Synthetic) &&
    !f.is(Flags.Artifact) && s.privateWithin.isEmpty && !s.name.contains("$$") && !s.name.startsWith("$") && !s.name.contains("$default$") &&
    !s.fullName.startsWith("com.anjunar.scalaee.reflection.generated")

  /** The full name without the `$` of objects and the package object of a file's top-level definitions. */
  private def name(s: Symbol): String =
    val n = s.fullName.replaceAll("[^.]*\\$package\\$?\\.", "").replace("$.", ".").stripSuffix("$")
    if n.startsWith("scala.Predef.") then n.stripPrefix("scala.Predef.")
    else if n.startsWith("scala.package.") then "scala." + n.stripPrefix("scala.package.")
    else n

  private def classHeader(c: ClassDef): String =
    val s = c.symbol
    val f = s.flags
    val kind =
      if f.is(Flags.Module) then "object"
      else if f.is(Flags.Trait) then "trait"
      else if f.is(Flags.Enum) then "enum"
      else "class"
    val mods = Seq(
      if f.is(Flags.Sealed) && !f.is(Flags.Enum) then "sealed " else "",
      if f.is(Flags.Abstract) && !f.is(Flags.Trait) && !f.is(Flags.Enum) then "abstract " else "",
      if f.is(Flags.Final) && !f.is(Flags.Module) then "final " else "",
      if f.is(Flags.Case) then "case " else "",
      if f.is(Flags.Protected) then "protected " else ""
    ).mkString
    val tparams =
      if f.is(Flags.Module) then ""
      else typeParams(c.constructor.leadingTypeParams, Some(s))
    val parents = c.parents
      .map {
        case t: TypeTree => t.tpe
        case t: Term     => t.tpe
        case t           => t.symbol.typeRef
      }
      .map(render)
      .filterNot(p => p == "java.lang.Object" || p == "scala.Any" || p == "scala.AnyRef")
    val ext   = if parents.isEmpty then "" else " extends " + parents.mkString(", ")
    val annos = annotations(s)
    annos + mods + kind + " " + name(s) + tparams + ext

  private def annotations(s: Symbol): String =
    s.annotations
      .filterNot(a => a.tpe.typeSymbol.fullName.startsWith("scala.annotation.internal."))
      .map { a =>
        // An argument the compiler filled in from the annotation class's default (`<init>$default$N`) is not written in
        // the source and says nothing about this API: an annotation class that gains a parameter with a default (as
        // Reflection's `@proxied` did at its 1.0 freeze, E-C49) leaves the listing as it was.
        val args = a match
          case Apply(_, args) =>
            val written = args.map(_.show).filterNot(_.contains("$lessinit$greater$default$"))
            if written.isEmpty then "" else written.mkString("(", ", ", ")")
          case _ => ""
        "@" + name(a.tpe.typeSymbol) + args + " "
      }
      .sorted
      .mkString

  private def members(c: ClassDef): List[String] =
    val s       = c.symbol
    val module  = s.flags.is(Flags.Module)
    val trait_  = s.flags.is(Flags.Trait)
    val enum_   = s.flags.is(Flags.Enum)
    val ctor    = if module || trait_ || enum_ || !listed(c.constructor.symbol) then Nil else List(renderDef(c.constructor, s))
    val body = c.body.flatMap {
      case d: DefDef if listed(d.symbol)                                     => List(renderDef(d, s))
      case v: ValDef if listed(v.symbol) && !v.symbol.flags.is(Flags.Module) => List(renderVal(v))
      case t: TypeDef if listed(t.symbol)                                    => List("type " + t.name + typeRhs(t))
      case _                                                                 => Nil
    }
    // The cases of an enum are values of its companion, which the compiler writes; they are listed with the enum.
    val cases =
      if !enum_ then Nil
      else
        s.companionModule.moduleClass.tree match
          case m: ClassDef =>
            m.body.collect { case v: ValDef if v.symbol.flags.is(Flags.Enum) && v.symbol.flags.is(Flags.Case) => "case " + v.name }
          case _ => Nil
    ctor ++ body ++ cases

  private def modifiers(s: Symbol): String =
    val f = s.flags
    Seq(
      if f.is(Flags.Deferred) then "abstract " else "",
      if f.is(Flags.Override) then "override " else "",
      if f.is(Flags.Final) then "final " else "",
      if f.is(Flags.Protected) then "protected " else "",
      if f.is(Flags.Transparent) then "transparent " else "",
      if f.is(Flags.Inline) then "inline " else "",
      if f.is(Flags.Implicit) then "implicit " else ""
    ).mkString

  private def renderDef(d: DefDef, owner: Symbol): String =
    val s      = d.symbol
    val isCtor = s.isClassConstructor
    val defaults = defaultGetters(s, owner)
    var index    = 0
    val clauses = d.paramss.map {
      case c: TypeParamClause => if isCtor then "" else typeParams(c.params)
      case c: TermParamClause =>
        val prefix = if c.isGiven then "using " else if c.isImplicit then "implicit " else ""
        c.params
          .map { p =>
            index += 1
            val default =
              if p.symbol.flags.is(Flags.HasDefault) then
                " = " + defaults.get(index).getOrElse("?")
              else ""
            (if p.name.startsWith("x$") then "" else p.name + ": ") + render(p.tpt.tpe) + default
          }
          .mkString("(" + prefix, ", ", ")")
    }
    val given_ = if s.flags.is(Flags.Given) then "given " else ""
    if isCtor then modifiers(s) + "def this" + clauses.mkString
    else modifiers(s) + given_ + "def " + s.name + clauses.mkString + ": " + render(d.returnTpt.tpe)

  /** The default arguments of a method or constructor, by the position of the parameter (from 1). */
  private def defaultGetters(s: Symbol, owner: Symbol): Map[Int, String] =
    val prefix = (if s.isClassConstructor then "$lessinit$greater" else s.name) + "$default$"
    val holder = if s.isClassConstructor then owner.companionModule.moduleClass else owner
    if holder.isNoSymbol then Map.empty
    else
      holder.declaredMethods
        .filter(_.name.startsWith(prefix))
        .flatMap { g =>
          val i = g.name.stripPrefix(prefix).toIntOption
          val rhs = g.tree match
            case DefDef(_, _, _, Some(body)) => Some(body.show)
            case _                           => None
          i.zip(rhs)
        }
        .toMap

  private def renderVal(v: ValDef): String =
    val s = v.symbol
    val f = s.flags
    if f.is(Flags.Enum) && f.is(Flags.Case) then "case " + s.name
    else
      val kw = if f.is(Flags.Given) then "given" else if f.is(Flags.Mutable) then "var" else if f.is(Flags.Lazy) then "lazy val" else "val"
      modifiers(s) + kw + " " + s.name + ": " + render(v.tpt.tpe)

  /** Type parameters; those of a class constructor carry no variance, so a class's are looked up on the class. */
  private def typeParams(ps: List[TypeDef], cls: Option[Symbol] = None): String =
    if ps.isEmpty then ""
    else
      ps.map { p =>
        val f        = cls.map(_.typeMember(p.name)).filterNot(_.isNoSymbol).getOrElse(p.symbol).flags
        val variance = if f.is(Flags.Covariant) then "+" else if f.is(Flags.Contravariant) then "-" else ""
        variance + p.name + typeRhs(p)
      }.mkString("[", ", ", "]")

  private def typeRhs(t: TypeDef): String = t.rhs match
    case b: TypeBoundsTree => bounds(b.low.tpe, b.hi.tpe)
    case other: TypeTree   => " = " + render(other.tpe)
    case other             => " = " + other.show

  private def bounds(lo: TypeRepr, hi: TypeRepr): String =
    (if lo =:= TypeRepr.of[Nothing] then "" else " >: " + render(lo)) +
      (if hi =:= TypeRepr.of[Any] then "" else " <: " + render(hi))

  /** A type with full names, independent of the compiler's printer. */
  private def render(t: TypeRepr): String = t match
    case AppliedType(tycon, List(arg)) if tycon.typeSymbol.name == "<repeated>" => render(arg) + "*"
    case AppliedType(tycon, args) if tycon.typeSymbol.fullName.matches("scala\\.Function\\d+") =>
      val params = args.init.map(render)
      (if params.size == 1 then params.head else params.mkString("(", ", ", ")")) + " => " + render(args.last)
    case AppliedType(tycon, args) if tycon.typeSymbol.fullName.matches("scala\\.Tuple\\d+") =>
      args.map(render).mkString("(", ", ", ")")
    case AppliedType(tycon, args) => render(tycon) + args.map(render).mkString("[", ", ", "]")
    case ByNameType(u)            => "=> " + render(u)
    case TypeBounds(lo, hi)       => "?" + bounds(lo, hi)
    case AndType(a, b)            => render(a) + " & " + render(b)
    case OrType(a, b)             => render(a) + " | " + render(b)
    case ConstantType(c)          => c.show
    case t: TypeRef if t.typeSymbol.flags.is(Flags.Param) => t.typeSymbol.name
    case t: TypeRef               => name(t.typeSymbol)
    case t: TermRef               => name(t.termSymbol) + ".type"
    case AnnotatedType(AppliedType(_, List(arg)), a) if a.tpe.typeSymbol.fullName == "scala.annotation.internal.Repeated" =>
      render(arg) + "*"
    case t: AnnotatedType         => render(t.underlying)
    case other                    => other.show
