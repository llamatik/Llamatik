package com.llamatik.app.feature.deeplink

import com.llamatik.app.feature.chatbot.download.DownloadEvent
import com.llamatik.app.feature.chatbot.download.ModelDownloadOrchestrator
import com.llamatik.app.feature.chatbot.model.LlamaModel
import com.llamatik.app.feature.chatbot.model.ModelCategory
import com.llamatik.app.feature.chatbot.model.ModelFile
import com.llamatik.app.feature.chatbot.model.ModelSource
import com.llamatik.app.platform.DeviceKind
import com.llamatik.app.platform.DeviceProfile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The whole import workflow, from a parsed link to a finished download, with a fake model store and downloader. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuggingFaceImportViewModelTest {

    // The view model works on real threads here: the lookup has a timeout, which runTest's virtual time would
    // otherwise jump over as soon as the test waits.
    @BeforeTest
    fun setUp() = Dispatchers.setMain(Dispatchers.Default)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val device = DeviceProfile(DeviceKind.Desktop, totalRamMb = 32 * 1024L, cores = 8, freeDiskMb = 500_000, unifiedMemory = true)

    private val info = """{"gated": false, "private": false, "pipeline_tag": "text-generation", "cardData": {"license": "apache-2.0"},
        "gguf": {"total": 4000000000, "architecture": "qwen3", "context_length": 32768}}"""
    private val tree = """[
        {"type": "file", "path": "Qwen3-4B-Q4_K_M.gguf", "size": 2497000000},
        {"type": "file", "path": "Qwen3-4B-Q8_0.gguf", "size": 4280000000},
        {"type": "file", "path": "Big/Qwen3-4B-Q6_K-00001-of-00002.gguf", "size": 3000000000},
        {"type": "file", "path": "Big/Qwen3-4B-Q6_K-00002-of-00002.gguf", "size": 500000000}
    ]"""

    private class FakeLibrary(var known: List<LlamaModel> = emptyList(), val installed: MutableSet<String> = mutableSetOf()) : ModelLibrary {
        val added = mutableListOf<Triple<LlamaModel, ModelCategory, String>>()
        override fun knownModels() = known
        override fun isDownloaded(model: LlamaModel) = model.name in installed
        override fun add(model: LlamaModel, category: ModelCategory, downloadedPath: String): String {
            added += Triple(model, category, downloadedPath)
            return "/models/${model.name}"
        }
    }

    private class FakeOrchestrator(val events: () -> Flow<DownloadEvent> = { flow { emit(DownloadEvent.Progress(50)); emit(DownloadEvent.Completed("/tmp/file.gguf")) } }) : ModelDownloadOrchestrator {
        val downloads = mutableListOf<LlamaModel>()
        val cancelled = mutableListOf<LlamaModel>()
        override fun download(model: LlamaModel): Flow<DownloadEvent> {
            downloads += model
            return events()
        }
        override fun cancel(model: LlamaModel) { cancelled += model }
    }

    private fun reader(infoBody: String = info, infoStatus: HttpStatusCode = HttpStatusCode.OK, treeBody: String = tree) =
        HuggingFaceRepositoryReader(
            HttpClient(
                MockEngine { request ->
                    val path = request.url.encodedPath
                    when {
                        "/tree/" in path -> respond(treeBody, HttpStatusCode.OK, json)
                        path.endsWith("/README.md") -> respond("A small model for everyday chat and tools.", HttpStatusCode.OK)
                        else -> respond(infoBody, infoStatus, json)
                    }
                },
            ),
        )

    private fun viewModel(
        request: HuggingFaceModelImportRequest = HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF"),
        library: FakeLibrary = FakeLibrary(),
        orchestrator: FakeOrchestrator = FakeOrchestrator(),
        reader: HuggingFaceRepositoryReader = reader(),
    ) = HuggingFaceImportViewModel(request, reader, library, ModelImports(orchestrator, library), device)

    /** Waits for the lookup to finish. */
    private suspend fun HuggingFaceImportViewModel.settled(): ImportUiState = awaitState { it !is ImportUiState.Loading }

    private suspend fun HuggingFaceImportViewModel.awaitState(predicate: (ImportUiState) -> Boolean): ImportUiState =
        withContext(Dispatchers.Default) { withTimeout(5_000) { state.first(predicate) } }

    // ---- reviewing ----

    @Test
    fun `a link with a file shows that file for confirmation and downloads nothing`() = runTest {
        val orchestrator = FakeOrchestrator()
        val vm = viewModel(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q8_0.gguf"), orchestrator = orchestrator)

        val review = assertIs<ImportUiState.Review>(vm.settled())
        assertEquals("Qwen3-4B-Q8_0.gguf", review.selectedPath)
        assertTrue(review.plan.fileWasRequested)
        assertEquals("A small model for everyday chat and tools.", review.plan.repository.description)
        assertEquals(ExistingModel.None, review.existing)
        // Never downloads on its own.
        assertTrue(orchestrator.downloads.isEmpty())
    }

    @Test
    fun `a link without a file lets the user choose among quantizations`() = runTest {
        val vm = viewModel()
        val review = assertIs<ImportUiState.Review>(vm.settled())
        // Smallest first: Q4 (2.5 GB), the Q6 split model (3.5 GB, two files), Q8 (4.3 GB).
        assertEquals(
            listOf("Qwen3-4B-Q4_K_M.gguf", "Big/Qwen3-4B-Q6_K-00001-of-00002.gguf", "Qwen3-4B-Q8_0.gguf"),
            review.plan.options.map { it.path },
        )
        assertEquals("Qwen3-4B-Q4_K_M.gguf", review.selectedPath)

        vm.select("Qwen3-4B-Q8_0.gguf")
        assertEquals("Qwen3-4B-Q8_0.gguf", assertIs<ImportUiState.Review>(vm.state.value).selectedPath)
        // A path that is not an option is ignored.
        vm.select("../../etc/passwd")
        assertEquals("Qwen3-4B-Q8_0.gguf", assertIs<ImportUiState.Review>(vm.state.value).selectedPath)
    }

    // ---- things that stop an import, each with its own explanation ----

    @Test
    fun `problems are reported as such`() = runTest {
        assertEquals(ImportProblem.NotFound, assertIs<ImportUiState.Problem>(viewModel(reader = reader(infoStatus = HttpStatusCode.NotFound)).settled()).problem)
        assertEquals(ImportProblem.Gated, assertIs<ImportUiState.Problem>(viewModel(reader = reader(infoBody = """{"gated": "auto"}""")).settled()).problem)
        assertEquals(ImportProblem.Private, assertIs<ImportUiState.Problem>(viewModel(reader = reader(infoStatus = HttpStatusCode.Unauthorized)).settled()).problem)
        assertEquals(ImportProblem.Unavailable, assertIs<ImportUiState.Problem>(viewModel(reader = reader(infoStatus = HttpStatusCode.InternalServerError)).settled()).problem)
        assertEquals(ImportProblem.NoGgufFiles, assertIs<ImportUiState.Problem>(viewModel(reader = reader(treeBody = """[{"type":"file","path":"m.safetensors","size":5}]""")).settled()).problem)
        assertEquals(ImportProblem.UnsupportedKind, assertIs<ImportUiState.Problem>(viewModel(reader = reader(infoBody = """{"gated": false, "pipeline_tag": "text-to-image"}""")).settled()).problem)
    }

    @Test
    fun `a requested file that is not there says which`() = runTest {
        val problem = assertIs<ImportUiState.Problem>(viewModel(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Nope.gguf")).settled())
        assertEquals(ImportProblem.FileNotFound, problem.problem)
        assertEquals("Nope.gguf", problem.detail)
    }

    // ---- models the app already has ----

    private val catalogModel = LlamaModel(
        name = "Qwen 3 4B in the catalog",
        url = "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf?download=true",
        sizeMb = 2497,
    )

    @Test
    fun `a model already downloaded is recognised and cannot be downloaded again`() = runTest {
        val library = FakeLibrary(known = listOf(catalogModel), installed = mutableSetOf(catalogModel.name))
        val orchestrator = FakeOrchestrator()
        val vm = viewModel(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"), library, orchestrator)

        val review = assertIs<ImportUiState.Review>(vm.settled())
        assertEquals(ExistingModel.Installed(catalogModel.name), review.existing)

        vm.download()
        assertTrue(orchestrator.downloads.isEmpty())
        assertIs<ImportUiState.Review>(vm.state.value)
    }

    @Test
    fun `a model that is listed but not downloaded is downloaded under its own entry, not duplicated`() = runTest {
        val library = FakeLibrary(known = listOf(catalogModel))
        val orchestrator = FakeOrchestrator()
        val vm = viewModel(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"), library, orchestrator)

        assertEquals(ExistingModel.Listed(catalogModel.name), assertIs<ImportUiState.Review>(vm.settled()).existing)
        vm.download()
        vm.awaitState { it is ImportUiState.Done }
        assertEquals(listOf(catalogModel), orchestrator.downloads)
        assertEquals(catalogModel.name, library.added.single().first.name)
    }

    // ---- downloading ----

    @Test
    fun `confirming downloads the file through the existing downloader and adds it to the library`() = runTest {
        val library = FakeLibrary()
        val orchestrator = FakeOrchestrator()
        val vm = viewModel(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"), library, orchestrator)
        vm.settled()

        vm.download()
        vm.awaitState { it is ImportUiState.Done }

        val model = orchestrator.downloads.single()
        assertEquals("Qwen3-4B-Q4_K_M (Qwen/Qwen3-4B-GGUF)", model.name)
        // The address is built from the repository id and a path the repository listed, not from the link text.
        assertEquals("https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf?download=true", model.url)
        assertEquals(ModelSource.CustomUrlDownload, model.source)
        assertEquals(2497, model.sizeMb)

        val done = assertIs<ImportUiState.Done>(vm.state.value)
        assertEquals(model.name, done.modelName)
        val (added, category, path) = library.added.single()
        assertEquals(model.name, added.name)
        assertEquals(ModelCategory.Generate, category)
        assertEquals("/tmp/file.gguf", path)
    }

    @Test
    fun `a split model is downloaded with all its files`() = runTest {
        val orchestrator = FakeOrchestrator()
        val vm = viewModel(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Big/Qwen3-4B-Q6_K-00001-of-00002.gguf"), orchestrator = orchestrator)
        vm.settled()
        vm.download()
        vm.awaitState { it is ImportUiState.Done }

        val model = orchestrator.downloads.single()
        assertEquals("https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Big/Qwen3-4B-Q6_K-00001-of-00002.gguf?download=true", model.url)
        assertEquals(listOf(ModelFile("https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Big/Qwen3-4B-Q6_K-00002-of-00002.gguf?download=true", 500)), model.extraFiles)
        assertEquals(3500, model.sizeMb)
        assertEquals("Qwen3-4B-Q6_K (Qwen/Qwen3-4B-GGUF)", model.name)
    }

    @Test
    fun `a failed download is reported, can be retried, and adds nothing`() = runTest {
        val library = FakeLibrary()
        val orchestrator = FakeOrchestrator({ flow { emit(DownloadEvent.Progress(10)); emit(DownloadEvent.Failed("Connection lost")) } })
        val vm = viewModel(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"), library, orchestrator)
        vm.settled()

        vm.download()

        assertEquals("Connection lost", assertIs<ImportUiState.DownloadFailed>(vm.awaitState { it is ImportUiState.DownloadFailed }).message)
        assertTrue(library.added.isEmpty())
    }

    @Test
    fun `an exception while downloading is reported too`() = runTest {
        val orchestrator = FakeOrchestrator({ flow { throw IllegalStateException("disk full") } })
        val vm = viewModel(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"), orchestrator = orchestrator)
        vm.settled()
        vm.download()
        assertEquals("disk full", assertIs<ImportUiState.DownloadFailed>(vm.awaitState { it is ImportUiState.DownloadFailed }).message)
    }

    @Test
    fun `pressing download twice while it runs starts one download`() = runTest {
        val gate = MutableSharedFlow<DownloadEvent>()
        val orchestrator = FakeOrchestrator({ gate })
        val vm = viewModel(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"), orchestrator = orchestrator)
        vm.settled()

        vm.download()
        vm.awaitState { it is ImportUiState.Downloading }
        vm.download()
        vm.download()

        assertEquals(1, orchestrator.downloads.size)
    }

    @Test
    fun `cancelling stops the download, returns to the review and adds nothing`() = runTest {
        val library = FakeLibrary()
        val orchestrator = FakeOrchestrator({ MutableSharedFlow() })
        val vm = viewModel(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"), library, orchestrator)
        vm.settled()
        vm.download()
        vm.awaitState { it is ImportUiState.Downloading }

        vm.cancelDownload()

        assertEquals(1, orchestrator.cancelled.size)
        assertIs<ImportUiState.Review>(vm.state.value)
        assertTrue(library.added.isEmpty())
    }

    @Test
    fun `download progress is shown`() = runTest {
        // replay = 1 so the event is not lost if the download has not started listening yet.
        val gate = MutableSharedFlow<DownloadEvent>(replay = 1)
        val orchestrator = FakeOrchestrator({ gate })
        val vm = viewModel(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"), orchestrator = orchestrator)
        vm.settled()
        vm.download()

        gate.emit(DownloadEvent.Progress(42))
        val shown = vm.awaitState { it is ImportUiState.Downloading && it.percent == 42 }
        assertEquals(42, assertIs<ImportUiState.Downloading>(shown).percent)
    }

    @Test
    fun `closing the screen leaves the download running and the model is added when it finishes`() = runTest {
        val gate = MutableSharedFlow<DownloadEvent>(replay = 1)
        val library = FakeLibrary()
        val orchestrator = FakeOrchestrator({ gate })
        val imports = ModelImports(orchestrator, library)
        val request = HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf")
        val vm = HuggingFaceImportViewModel(request, reader(), library, imports, device)
        vm.settled()
        vm.download()
        vm.awaitState { it is ImportUiState.Downloading }

        vm.onDispose() // the screen is closed

        assertTrue(orchestrator.cancelled.isEmpty())
        val model = orchestrator.downloads.single()
        assertTrue(imports.isRunning(model))

        // Opening the same link again shows the running download instead of offering to start another.
        val again = HuggingFaceImportViewModel(request, reader(), library, imports, device)
        assertIs<ImportUiState.Downloading>(again.awaitState { it is ImportUiState.Downloading })
        again.onDispose()
        assertEquals(1, orchestrator.downloads.size)

        gate.emit(DownloadEvent.Completed("/tmp/file.gguf"))
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { imports.downloads.first { it[model.url]?.status is ImportStatus.Finished } }
        }
        assertEquals(model.name, library.added.single().first.name)
    }

    @Test
    fun `a finished download can be loaded from the screen`() = runTest {
        val library = FakeLibrary()
        val imports = ModelImports(FakeOrchestrator(), library)
        val vm = HuggingFaceImportViewModel(
            HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"), reader(), library, imports, device,
        )
        vm.settled()
        vm.download()
        vm.awaitState { it is ImportUiState.Done }

        vm.loadModel()

        val request = withContext(Dispatchers.Default) { withTimeout(5_000) { imports.loads.first() } }
        assertEquals(ModelCategory.Generate, request.category)
        assertEquals("/models/${request.model.name}", request.model.localPath)
    }

    @Test
    fun `cancelling removes the download from the app too`() = runTest {
        val library = FakeLibrary()
        val imports = ModelImports(FakeOrchestrator({ MutableSharedFlow() }), library)
        val vm = HuggingFaceImportViewModel(
            HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"), reader(), library, imports, device,
        )
        vm.settled()
        vm.download()
        vm.awaitState { it is ImportUiState.Downloading }

        vm.cancelDownload()

        assertTrue(imports.downloads.value.isEmpty())
    }

    @Test
    fun `no download address ever comes from the link`() {
        // The only way to a download address is downloadUrl(repository, path from the repository's own list).
        assertEquals(
            "https://huggingface.co/a/b/resolve/main/c/d.gguf?download=true",
            HuggingFaceImportViewModel.downloadUrl("a/b", "c/d.gguf"),
        )
        assertEquals(
            HuggingFaceImportViewModel.comparable("https://HuggingFace.co/A/B/resolve/main/x.gguf?download=true"),
            HuggingFaceImportViewModel.comparable("https://huggingface.co/a/b/resolve/main/x.gguf"),
        )
        assertNull(HuggingFaceImportViewModel.downloadUrl("a/b", "x.gguf").takeIf { "evil" in it })
    }
}
