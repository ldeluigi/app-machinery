package app.machinery.bump

import io.kotest.core.spec.style.FunSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File

class MachineryTest :
    FunSpec({
        /** A repository with the version files the machinery reads. */
        fun repository(targetSdk: String = "37"): File =
            tempdir().also { root ->
                File(root, ".java-version").writeText("21\n")
                File(root, "gradle").mkdirs()
                File(root, "gradle/libs.versions.toml").writeText(
                    """
                    [versions]
                    android-compileSdk = "37"
                    android-targetSdk = "$targetSdk"
                    android-minSdk = "26"
                    """.trimIndent() + "\n",
                )
            }

        test("versions only move forward") {
            Machinery.isNewer("25", "21") shouldBe true
            Machinery.isNewer("21", "25") shouldBe false
            Machinery.isNewer("v0.37.0", "v0.36.9") shouldBe true
            Machinery.isNewer("v0.36.0", "v0.36.0") shouldBe false
        }

        test("upstream indexes are parsed") {
            val repositoryXml =
                """<p path="platforms;android-36"/><p path="platforms;android-37.2"/>""" +
                    """<p path="platforms;android-37.10"/><p path="platforms;android-37"/>""" +
                    """<p path="platforms;android-38-beta1"/><p path="platforms;android-33-ext4"/>"""
            Machinery.latestAndroidApi(repositoryXml) shouldBe "37.10"
            Machinery.latestJdkLts("""{"available_lts_releases":[17,21,25],"most_recent_lts": 25}""") shouldBe 25
        }

        test("version files and the catalog are bumped in place") {
            val root = repository(targetSdk = "36")
            val bumps = Machinery(root).apply(Latest(jdkLts = 21, androidApi = "38"))
            bumps.filter { it.changed }.map { it.name } shouldBe listOf("compileSdk", "targetSdk")
            File(root, "gradle/libs.versions.toml").readText() shouldBe
                """
                [versions]
                android-compileSdk = "38"
                android-targetSdk = "38"
                android-minSdk = "26"
                """.trimIndent() + "\n"
        }

        test("a minor release moves the compileSdk only, and a major one moves past it") {
            val root = repository()
            val catalog = File(root, "gradle/libs.versions.toml")
            Machinery(root).apply(Latest(null, androidApi = "37.2")).filter { it.changed }.map { it.name } shouldBe
                listOf("compileSdk")
            catalog.readText() shouldContain
                """
                android-compileSdk = "37.2"
                android-targetSdk = "37"
                """.trimIndent() + "\n"
            Machinery(root).apply(Latest(null, androidApi = "37.1")).none { it.changed } shouldBe true
            Machinery(root).apply(Latest(null, androidApi = "38")).filter { it.changed }.map { it.name } shouldBe
                listOf("compileSdk", "targetSdk")
            catalog.readText() shouldContain
                """
                android-compileSdk = "38"
                android-targetSdk = "38"
                """.trimIndent() + "\n"
        }

        test("unknown latest versions leave files untouched") {
            Machinery(repository()).apply(Latest(null, null)).none { it.changed } shouldBe true
        }

        test("the agents' tool versions pinned in the machinery move forward") {
            val root = tempdir()
            File(root, ".github/actions/copilot").mkdirs()
            File(root, ".github/workflows").mkdirs()
            File(root, ".github/actions/copilot/action.yml").writeText(
                """
                inputs:
                  prompt:
                    required: true
                  cli-version:
                    description: The CLI
                    default: 1.0.103
                """.trimIndent() + "\n",
            )
            File(root, ".github/workflows/ci.yml").writeText("run: npm i -g @anthropic-ai/claude-code@2.1.303\n")
            File(root, ".github/workflows/self-ci.yml").writeText(
                """
                env:
                  ACTIONLINT_VERSION: 1.7.12
                run: lint
                """.trimIndent() + "\n",
            )
            val latest = Latest(null, null, copilotCli = "1.0.110", claudeCode = "2.1.299", actionlint = "1.8.0")
            val bumps = Machinery(root).apply(latest)
            bumps.filter { it.changed }.map { it.name } shouldBe listOf("Copilot CLI", "actionlint")
            File(root, ".github/actions/copilot/action.yml").readText() shouldContain "default: 1.0.110\n"
            File(root, ".github/workflows/ci.yml").readText() shouldContain "claude-code@2.1.303"
            File(root, ".github/workflows/self-ci.yml").readText() shouldContain "ACTIONLINT_VERSION: 1.8.0\n"
            Machinery.releaseVersion("""{"tag_name": "v1.0.110"}""") shouldBe "1.0.110"
            Machinery.npmVersion("""{"name":"x","version":"2.1.310"}""") shouldBe "2.1.310"
        }

        test("an app without the SDK levels in its catalog only gets its JDK bumped") {
            val root = tempdir().also { File(it, ".java-version").writeText("21\n") }
            Machinery(root).apply(Latest(jdkLts = 25, androidApi = "38")).map { it.name } shouldBe listOf("JDK LTS")
            File(root, ".java-version").readText() shouldBe "25\n"
        }
    })
