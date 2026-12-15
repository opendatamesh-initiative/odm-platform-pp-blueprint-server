package org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.updatedataproduct;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opendatamesh.platform.git.git.GitOperation;
import org.opendatamesh.platform.git.model.Repository;
import org.opendatamesh.platform.git.model.RepositoryPointerBranch;
import org.opendatamesh.platform.git.model.RepositoryPointerTag;
import org.opendatamesh.platform.git.model.Tag;
import org.opendatamesh.platform.git.provider.GitProvider;
import org.opendatamesh.platform.git.provider.GitProviderIdentifier;
import org.opendatamesh.platform.pp.blueprint.blueprint.entities.Blueprint;
import org.opendatamesh.platform.pp.blueprint.blueprint.entities.BlueprintRepo;
import org.opendatamesh.platform.pp.blueprint.blueprint.entities.BlueprintRepoProviderType;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.BlueprintDataProductDescriptorService;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.BlueprintDataProductDescriptorService.UnreadableDescriptorException;
import org.opendatamesh.platform.pp.blueprint.blueprintversion.services.usecases.instantiate.SourceRepositoryDto;
import org.opendatamesh.platform.pp.blueprint.exceptions.InternalException;
import org.opendatamesh.platform.pp.blueprint.git.provider.GitProviderFactory;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UpdateDataProductGitOutboundPortImplTest {

    private static final int PAGE_SIZE = UpdateDataProductGitOutboundPortImpl.TAG_PAGE_SIZE;

    private GitProvider gitProvider;
    private GitOperation gitOperation;
    private UpdateDataProductGitOutboundPortImpl port;
    private final Repository repository = new Repository();

    @BeforeEach
    void setUp() {
        GitProviderFactory gitProviderFactory = mock(GitProviderFactory.class);
        gitProvider = mock(GitProvider.class);
        gitOperation = mock(GitOperation.class);
        when(gitProviderFactory.buildGitProvider(any(GitProviderIdentifier.class), any())).thenReturn(gitProvider);
        when(gitProvider.gitOperation()).thenReturn(gitOperation);
        port = new UpdateDataProductGitOutboundPortImpl(
                new HttpHeaders(), gitProviderFactory, new BlueprintDataProductDescriptorService());
    }

    @Test
    void whenTagsSpanSeveralPagesThenReadUntilShortPageAndFilterByPrefix() {
        List<String> all = IntStream.range(0, PAGE_SIZE * 2 + 3)
                .mapToObj(i -> i % 2 == 0 ? "blueprint-v1." + i + ".0" : "v1." + i + ".0")
                .toList();
        stubTagPages(pageable -> page(all, pageable));

        List<String> names = listTagNamesWithBoundProvider("blueprint-v");

        assertThat(names).containsExactlyElementsOf(all.stream().filter(n -> n.startsWith("blueprint-v")).toList());
        verify(gitProvider, times(3)).listTags(eq(repository), any(Pageable.class));
    }

    @Test
    void whenProviderIgnoresPageNumberThenStopWhenAPageBringsNoNewNames() {
        List<String> firstPage = IntStream.range(0, PAGE_SIZE).mapToObj(i -> "blueprint-v" + i).toList();
        stubTagPages(pageable -> tags(firstPage));

        List<String> names = listTagNamesWithBoundProvider("blueprint-v");

        assertThat(names).hasSize(PAGE_SIZE);
        verify(gitProvider, times(2)).listTags(eq(repository), any(Pageable.class));
    }

    @Test
    void whenFullPageIsFollowedByEmptyPageThenStop() {
        List<String> firstPage = IntStream.range(0, PAGE_SIZE).mapToObj(i -> "blueprint-v" + i).toList();
        stubTagPages(pageable -> pageable.getPageNumber() == 0 ? tags(firstPage) : tags(List.of()));

        List<String> names = listTagNamesWithBoundProvider("blueprint-v");

        assertThat(names).hasSize(PAGE_SIZE);
        verify(gitProvider, times(2)).listTags(eq(repository), any(Pageable.class));
    }

    /**
     * Pins current behaviour: a first page shorter than the requested size ends the listing even if the
     * provider has more tags (the short-page stop relies on providers honouring the page size).
     */
    @Test
    void whenFirstPageIsShorterThanRequestedThenStopEvenIfMoreTagsExist() {
        List<String> all = IntStream.range(0, 60).mapToObj(i -> "blueprint-v1." + i + ".0").toList();
        stubTagPages(pageable -> {
            int from = Math.min(pageable.getPageNumber() * 30, all.size());
            return tags(all.subList(from, Math.min(from + 30, all.size())));
        });

        List<String> names = listTagNamesWithBoundProvider("blueprint-v");

        assertThat(names).containsExactlyElementsOf(all.subList(0, 30));
        verify(gitProvider, times(1)).listTags(eq(repository), any(Pageable.class));
    }

    @Test
    void whenDescriptorCannotBeParsedThenUnreadableDescriptorException(@TempDir Path checkout) throws Exception {
        Files.writeString(checkout.resolve("descriptor.json"), "{ \"blueprint\": ");
        serveCheckout(checkout);

        assertThatThrownBy(() -> readDescriptorBlueprintWithBoundProvider("descriptor.json.vm"))
                .isInstanceOf(UnreadableDescriptorException.class)
                .hasMessageContaining("descriptor.json");
    }

    @Test
    void whenProviderIsNotBoundThenListTagNamesFails() {
        assertThatThrownBy(() -> port.listTagNames(repository, "blueprint-v"))
                .isInstanceOf(InternalException.class);
    }

    @Test
    void whenDescriptorIsJsonThenReadBlueprintBlock(@TempDir Path checkout) throws Exception {
        Files.createDirectories(checkout.resolve("templates"));
        Files.writeString(checkout.resolve("templates/descriptor.json"), """
                {"dataProductDescriptor": "1.0.0",
                 "blueprint": {"blueprintName": "sales", "blueprintVersionNumber": "1.2.0",
                               "parameters": {"tier": "gold", "days": 365}}}
                """);
        serveCheckout(checkout);

        Optional<org.opendatamesh.dpds.model.blueprint.Blueprint> blueprint = readDescriptorBlueprintWithBoundProvider("templates/descriptor.json.vm");

        assertThat(blueprint).isPresent();
        assertThat(blueprint.get().getParameters().path("days").asInt()).isEqualTo(365);
    }

    @Test
    void whenDescriptorIsYamlThenReadBlueprintBlock(@TempDir Path checkout) throws Exception {
        Files.writeString(checkout.resolve("descriptor.yaml"), """
                dataProductDescriptor: 1.0.0
                blueprint:
                  blueprintName: sales
                  blueprintVersionNumber: 1.2.0
                  parameters:
                    tier: gold
                """);
        serveCheckout(checkout);

        Optional<org.opendatamesh.dpds.model.blueprint.Blueprint> blueprint = readDescriptorBlueprintWithBoundProvider("./descriptor.yaml.vm");

        assertThat(blueprint).isPresent();
        assertThat(blueprint.get().getBlueprintVersionNumber()).isEqualTo("1.2.0");
        assertThat(blueprint.get().getParameters().path("tier").asText()).isEqualTo("gold");
    }

    @Test
    void whenDescriptorFileOrBlockIsMissingThenEmpty(@TempDir Path checkout) throws Exception {
        Files.writeString(checkout.resolve("descriptor.json"), "{\"dataProductDescriptor\": \"1.0.0\"}");
        serveCheckout(checkout);

        assertThat(readDescriptorBlueprintWithBoundProvider("descriptor.json.vm")).isEmpty();
        assertThat(readDescriptorBlueprintWithBoundProvider("missing/descriptor.json.vm")).isEmpty();
    }

    private List<String> listTagNamesWithBoundProvider(String prefix) {
        AtomicReference<List<String>> names = new AtomicReference<>();
        withBoundProvider(() -> names.set(port.listTagNames(repository, prefix)));
        return names.get();
    }

    private Optional<org.opendatamesh.dpds.model.blueprint.Blueprint> readDescriptorBlueprintWithBoundProvider(String descriptorTemplatePath) {
        AtomicReference<Optional<org.opendatamesh.dpds.model.blueprint.Blueprint>> blueprint = new AtomicReference<>();
        withBoundProvider(() -> blueprint.set(port.readDescriptorBlueprint(
                repository, new RepositoryPointerBranch("main"), descriptorTemplatePath)));
        return blueprint.get();
    }

    /**
     * The Git provider is bound by {@code openSources}; run {@code action} inside it, as the use case does.
     */
    private void withBoundProvider(Runnable action) {
        doAnswer(invocation -> {
            Consumer<File> consumer = invocation.getArgument(2);
            consumer.accept(new File("."));
            return null;
        }).when(gitOperation).readRepository(any(), any(RepositoryPointerTag.class), any());
        port.openSources(parentBlueprint(), List.of(new SourceRepositoryDto("__parent__", "v1.0.0", new Repository())),
                sourcePaths -> action.run());
    }

    private void serveCheckout(Path checkout) {
        doAnswer(invocation -> {
            Consumer<File> consumer = invocation.getArgument(2);
            consumer.accept(checkout.toFile());
            return null;
        }).when(gitOperation).readRepository(eq(repository), any(RepositoryPointerBranch.class), any());
    }

    private void stubTagPages(Function<Pageable, PageImpl<Tag>> pages) {
        when(gitProvider.listTags(eq(repository), any(Pageable.class)))
                .thenAnswer(invocation -> pages.apply(invocation.getArgument(1)));
    }

    private static PageImpl<Tag> page(List<String> all, Pageable pageable) {
        int from = (int) Math.min(pageable.getOffset(), all.size());
        int to = Math.min(from + pageable.getPageSize(), all.size());
        return tags(all.subList(from, to));
    }

    private static PageImpl<Tag> tags(List<String> names) {
        return new PageImpl<>(names.stream().map(name -> new Tag(name, "sha-" + name)).toList());
    }

    private static Blueprint parentBlueprint() {
        BlueprintRepo blueprintRepo = new BlueprintRepo();
        blueprintRepo.setProviderType(BlueprintRepoProviderType.GITHUB);
        blueprintRepo.setProviderBaseUrl("https://github.com");
        Blueprint blueprint = new Blueprint();
        blueprint.setBlueprintRepo(blueprintRepo);
        return blueprint;
    }
}
