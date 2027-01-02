package net.guizhanss.fastmachines.validation;

import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import io.github.thebusybiscuit.slimefun4.utils.itemstack.ItemStackWrapper;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.jar.JarFile;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** Test-only bootstrap evidence; contains no Kotlin code or bundled libraries. */
public final class BootstrapProbe extends JavaPlugin {
    private static final String KOTLIN_VERSION = "2.4.10";

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        try {
            require(sender instanceof ConsoleCommandSender, "console only");
            require(args.length == 3, "mode, boot and token required");
            require(Set.of("positive", "negative").contains(args[0]), "unknown fixture mode");
            require(Set.of("1", "2").contains(args[1]), "unknown boot");
            UUID.fromString(args[2]);
            verify(args[0], args[1], args[2]);
        } catch (Throwable failure) {
            StringWriter stack = new StringWriter();
            failure.printStackTrace(new PrintWriter(stack));
            getLogger().severe("FM_BOOTSTRAP_FAIL " + failure);
            try {
                Files.createDirectories(getDataFolder().toPath());
                Files.writeString(getDataFolder().toPath().resolve("failure.txt"), stack.toString());
            } catch (Exception ignored) {
                getLogger().severe("Could not retain bootstrap failure receipt");
            }
        }
        return true;
    }

    private void verify(String mode, String boot, String token) throws Exception {
        Path server = Path.of("").toRealPath();
        Plugin core = Bukkit.getPluginManager().getPlugin("Slimefun");
        Plugin addon = Bukkit.getPluginManager().getPlugin("FastMachines");
        require(core != null && core.isEnabled(), "core must remain enabled");
        Set<String> plugins = new TreeSet<>();
        Arrays.stream(Bukkit.getPluginManager().getPlugins()).forEach(plugin -> plugins.add(plugin.getName()));
        Set<String> allowed = Set.of("Slimefun", "FastMachines", getName());
        require(allowed.containsAll(plugins) && plugins.contains("Slimefun") && plugins.contains(getName()),
                "unexpected addon/library provider in isolated fixture: " + plugins);
        long registered = Slimefun.getRegistry().getAllSlimefunItems().stream()
                .filter(item -> item.getAddon().getName().equals("FastMachines"))
                .count();
        Map<String, String> receipt = new LinkedHashMap<>();
        receipt.put("schema", "1");
        receipt.put("result", "PASS");
        receipt.put("mode", mode);
        receipt.put("boot", boot);
        receipt.put("token", token);
        receipt.put("pid", Long.toString(ProcessHandle.current().pid()));
        receipt.put("runtime", Bukkit.getVersion());
        receipt.put("java_major", System.getProperty("java.specification.version"));
        receipt.put("plugins", String.join(",", plugins));
        receipt.put("core_version", core.getPluginMeta().getVersion());
        receipt.put("addon_version", addon == null ? "unloaded" : addon.getPluginMeta().getVersion());
        receipt.put("addon_enabled", Boolean.toString(addon != null && addon.isEnabled()));
        receipt.put("registered_items", Long.toString(registered));
        receipt.put("core_sha256", digest(server.resolve("plugins/Slimefun.jar")));
        receipt.put("addon_sha256", digest(server.resolve("plugins/FastMachines.jar")));

        if (mode.equals("positive")) {
            require(addon != null && addon.isEnabled(), "FastMachines must enable");
            require(registered > 0 && plugins.equals(allowed), "FastMachines must register its own items");
            ClassLoader loader = addon.getClass().getClassLoader();
            verifyIngredientIdentity(loader);
            receipt.put("ingredient_identity", "PASS");
            Class<?> kotlinVersion = Class.forName("kotlin.KotlinVersion", true, loader);
            String version = kotlinVersion.getField("CURRENT").get(null).toString();
            require(KOTLIN_VERSION.equals(version), "stdlib version mismatch: " + version);
            receipt.put("kotlin_version", version);
            verifyOrigin(server, kotlinVersion, loader, "stdlib", "kotlin-stdlib", receipt);

            Class<?> reflection = Class.forName("kotlin.reflect.jvm.internal.ReflectionFactoryImpl", true, loader);
            verifyOrigin(server, reflection, loader, "reflect", "kotlin-reflect", receipt);
            Object factory = reflection.getDeclaredConstructor().newInstance();
            require(reflection.getMethod("getOrCreateKotlinClass", Class.class).invoke(factory, String.class) != null,
                    "full Kotlin reflection factory is not usable");
            receipt.put("reflection_factory", factory.getClass().getName());
            Path reflectJar = Path.of(receipt.get("reflect_origin"));
            try (JarFile jar = new JarFile(reflectJar.toFile())) {
                String implementation = jar.getManifest().getMainAttributes().getValue("Implementation-Version");
                require(implementation != null && implementation.matches("2\\.4\\.10(?:[-+].*)?"),
                        "reflect implementation version mismatch: " + implementation);
                receipt.put("reflect_version", implementation);
            }
        } else {
            require(addon != null && !addon.isEnabled(), "missing libraries must gracefully disable the staged addon");
            require(registered == 0, "missing libraries must not leave registered addon items");
        }
        Files.createDirectories(getDataFolder().toPath());
        Path file = getDataFolder().toPath().resolve(mode + "-" + boot + ".json");
        require(!Files.exists(file), "refuse stale or duplicate bootstrap proof");
        Files.writeString(file, json(receipt));
        getLogger().info("FM_BOOTSTRAP_PASS mode=" + mode + " boot=" + boot + " token=" + token
                + " pid=" + receipt.get("pid"));
    }

    // Unregistered machine on a disposable server. Use the installed addon's class loader so
    // the missing-Kotlin negative control still has no runtime provider in this probe.
    @SuppressWarnings("unchecked")
    private static void verifyRandomRecipes(ClassLoader loader) throws Exception {
        String pkg = "net.guizhanss.fastmachines.";
        var wrapper = Class.forName(pkg + "core.items.ItemWrapper", true, loader);
        var companion = wrapper.getField("Companion").get(null);
        var wrap = companion.getClass().getMethod("of", ItemStack.class);
        var exact = Class.forName(pkg + "core.recipes.choices.ExactChoice", true, loader)
                .getConstructor(wrapper, int.class);
        var raw = Class.forName(pkg + "core.recipes.raw.RawRecipe", true, loader)
                .getConstructor(List.class, List.class);
        var type = Class.forName(pkg + "implementation.items.machines.slimefun.FastOreCrusher", true, loader);
        var machine = type.getConstructor(ItemGroup.class, SlimefunItemStack.class, RecipeType.class, ItemStack[].class)
                .newInstance(new ItemGroup(new NamespacedKey("fixture", "group"), new ItemStack(Material.BOOK)),
                        new SlimefunItemStack("FM_TEST_CRUSHER", Material.DISPENSER, "Probe"),
                        RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[9]);
        var recipeLoader = type.getMethod("getRecipeLoader").invoke(machine);
        var base = Class.forName(pkg + "core.recipes.loaders.RecipeLoader", true, loader);
        var getRaw = base.getDeclaredMethod("getRawRecipes");
        getRaw.setAccessible(true);
        var entries = (List<Object>) getRaw.invoke(recipeLoader);
        var first = new ItemStack(Material.IRON_INGOT, 6);
        Slimefun.getItemDataService().setItemData(first, "STEEL_INGOT");
        var other = first.clone();
        other.editMeta(meta -> meta.getPersistentDataContainer()
                .set(new NamespacedKey("fixture", "stock"), PersistentDataType.LONG, 91L));
        var keyA = wrap.invoke(companion, first);
        var keyB = wrap.invoke(companion, other);
        var keyC = wrap.invoke(companion, new ItemStack(Material.STICK));
        var gridCounter = Class.forName(pkg + "core.recipes.loaders.SlimefunMultiblockRecipeLoaderKt", true, loader)
                .getMethod("countRecipeInputs", ItemStack[].class);
        var copy = first.clone();
        copy.setAmount(2);
        var typed = first.clone();
        typed.editMeta(meta -> meta.getPersistentDataContainer()
                .set(new NamespacedKey("fixture", "stock"), PersistentDataType.INTEGER, 91));
        var typedKey = wrap.invoke(companion, typed);
        ItemStack[] grid = {first, null, other, first, new ItemStack(Material.AIR), copy, typed, first, other};
        var counts = (Map<?, ?>) gridCounter.invoke(null, (Object) grid);
        require(List.copyOf(counts.keySet()).equals(List.of(keyA, keyB, typedKey))
                && List.copyOf(counts.values()).equals(List.of(20, 12, 6)),
                "Repeated reference, cloned input, typed metadata or registration order lost");
        require(first.getAmount() == 6 && copy.getAmount() == 2 && other.getAmount() == 6,
                "Counting mutated a source ingredient");
        var direct = gridCounter.getDeclaringClass().getMethod("exactRecipeInputs", ItemStack[].class);
        var expected = List.of(exact.newInstance(keyA, 20), exact.newInstance(keyB, 12), exact.newInstance(typedKey, 6));
        var detached = (List<?>) direct.invoke(null, (Object) grid);
        require(detached.equals(expected), "Direct grid changed amounts, typed identity or first-seen order");
        require(direct.invoke(null, (Object) Arrays.copyOf(grid, 10)).equals(expected),
                "Indexed addon grid diverged at the size boundary");
        require(direct.invoke(null, (Object) new ItemStack[] {null, new ItemStack(Material.AIR)}).equals(List.of()),
                "Empty recipe grid gained an input");
        require(direct.invoke(null, (Object) new ItemStack[] {copy}).equals(List.of(exact.newInstance(keyA, 2))),
                "An independent input inherited another grid's amount");
        var counters = Class.forName(pkg + "core.recipes.loaders.GridInputs", true, loader);
        var shared = counters.getConstructor().newInstance();
        var count = counters.getMethod("count", ItemStack[].class);
        var workbench = counters.getMethod("workbench", ItemStack[].class);
        var asCrafting = Class.forName(pkg + "core.recipes.choices.CraftingChoice", true, loader)
                .getConstructor(exact.getDeclaringClass());
        var workbenchExpected = List.of(asCrafting.newInstance(expected.get(0)),
                asCrafting.newInstance(expected.get(1)), asCrafting.newInstance(expected.get(2)));
        var workbenchInputs = (List<?>) workbench.invoke(shared, (Object) grid);
        require(workbenchInputs.equals(workbenchExpected)
                && workbench.invoke(shared, (Object) Arrays.copyOf(grid, 10)).equals(workbenchExpected),
                "Workbench lost a typed variant, quantity, slot order or crafting matcher");
        var format = Class.forName(pkg + "core.recipes.loaders.RecipeLoaderKt", true, loader)
                .getMethod("registrationKey", Class.forName(pkg + "core.recipes.choices.RecipeChoice", true, loader));
        require(format.invoke(null, workbenchInputs.get(0)).equals(keyA + "x20")
                && format.invoke(null, exact.newInstance(keyC, 1)).equals(keyC + "x1"),
                "Registration label changed for a Slimefun ingredient or plain material");
        var labels = Class.forName(pkg + "core.recipes.loaders.RegistrationLabels", true, loader);
        var cache = labels.getConstructor().newInstance();
        var cachedFormat = format.getDeclaringClass().getMethod("registrationKey", format.getParameterTypes()[0], labels);
        var decorated = new ItemStack(Material.STICK);
        decorated.editMeta(meta -> meta.getPersistentDataContainer()
                .set(new NamespacedKey("fixture", "stock"), PersistentDataType.LONG, 91L));
        var decoratedKey = wrap.invoke(companion, decorated);
        for (int amount : new int[] {1, 9, 2, 10, Integer.MAX_VALUE, 1}) {
            for (Object key : List.of(keyA, keyB, typedKey, keyC, decoratedKey, keyC)) {
                var ingredient = exact.newInstance(key, amount);
                require(cachedFormat.invoke(null, ingredient, cache).equals(key + "x" + amount),
                        "Sort cache confused ingredient metadata, definition or quantity");
            }
        }
        var retained = (List<?>) count.invoke(shared, (Object) grid);
        require(retained.equals(expected), "Reused tables changed the initial grid");
        require(count.invoke(shared, (Object) new ItemStack[] {copy, copy}).equals(List.of(exact.newInstance(keyA, 4))),
                "Ingredients leaked between recipes");
        copy.setItemMeta(null);
        require(count.invoke(shared, (Object) new ItemStack[] {copy})
                .equals(List.of(exact.newInstance(wrap.invoke(companion, copy), 2))) && retained.equals(expected)
                && workbenchInputs.equals(workbenchExpected),
                "Previously seen ingredient was shared across grids");
        require(detached.equals(expected) && detached.hashCode() == expected.hashCode(),
                "Deferred component hash saw a mutation to an input stack");
        var next = (Map<?, ?>) gridCounter.invoke(null, (Object) new ItemStack[] {copy, copy});
        require(next.equals(Map.of(wrap.invoke(companion, copy), 4)) && counts.get(keyA).equals(20),
                "Recipe snapshot escaped the original grid");
        require(gridCounter.invoke(null, (Object) new ItemStack[] {first}).equals(Map.of(keyA, 6)),
                "Single ingredient path changed");

        Object a = exact.newInstance(keyA, 2);
        Object b = exact.newInstance(keyB, 2);
        Object c = exact.newInstance(keyC, 1);
        var sand = new ItemStack(Material.SAND);
        var stone = new ItemStack(Material.STONE);
        entries.add(raw.newInstance(List.of(a), List.of(sand)));
        entries.add(raw.newInstance(List.of(b), List.of(stone)));
        entries.add(raw.newInstance(List.of(a), List.of(sand)));
        entries.add(raw.newInstance(List.of(c, a), List.of(stone)));
        entries.add(raw.newInstance(List.of(a, c), List.of(sand)));
        var load = base.getDeclaredMethod("loadWithRandomRecipes");
        load.setAccessible(true);
        load.invoke(recipeLoader);
        var recipes = (List<?>) type.getMethod("getRecipes").invoke(machine);
        var recipe = Class.forName(pkg + "core.recipes.Recipe", true, loader);
        var plan = Class.forName(pkg + "core.recipes.RecipeCraftingKt", true, loader)
                .getMethod("createConsumptionPlan", recipe, Map.class, int.class);
        Map<List<?>, List<?>> results = new LinkedHashMap<>();
        for (Object entry : recipes) {
            var inputs = (List<?>) recipe.getMethod("getInputs").invoke(entry);
            var outputs = (List<?>) recipe.getMethod("getOutputs").invoke(entry);
            if (inputs.equals(List.of(c, a))) {
                require(plan.invoke(null, entry, Map.of(keyA, 2), 1) == null, "Missing second ingredient accepted");
                require(plan.invoke(null, entry, Map.of(keyC, 1, keyB, 2), 1) == null,
                        "Stock variant satisfied a different recipe");
                require(Map.of(keyA, 2, keyC, 1).equals(plan.invoke(null, entry, Map.of(keyC, 1, keyA, 6), 1)),
                        "Consumption plan did not reserve exact quantities");
            }
            require(results.put(inputs, outputs) == null, "Multiple groups reused the same input");
        }
        require(recipes.size() == 3 && List.of(sand, sand).equals(results.get(List.of(a)))
                && List.of(stone).equals(results.get(List.of(b))), "Random outputs crossed stock identities");
        require(List.of(stone, sand).equals(results.get(List.of(c, a))),
                "Second input, weight or registration order lost");
        var match = plan.getDeclaringClass().getMethod("matchingRecipes", List.class, Map.class, org.bukkit.World.class);
        var world = Bukkit.getWorlds().getFirst();
        var onlyA = (List<?>) match.invoke(null, recipes, Map.of(keyA, 6), world);
        require(onlyA.size() == 1 && List.of(sand, sand).equals(recipe.getMethod("getOutputs").invoke(onlyA.getFirst())),
                "Preview admitted another stock variant or missed the random recipe");
        require(((List<?>) match.invoke(null, recipes, Map.of(keyC, 1), world)).isEmpty(),
                "Preview reused materials across input refreshes");
        require(((List<?>) match.invoke(null, recipes, Map.of(keyC, 1, keyA, 6), world)).size() == 2,
                "Preview dropped the second ingredient");

        var standard = Class.forName(pkg + "core.recipes.StandardRecipe", true, loader)
                .getConstructor(List.class, ItemStack.class);
        var crafting = asCrafting.newInstance(c);
        var predicate = Class.forName(pkg + "core.recipes.choices.PredicateChoice", true, loader)
                .getConstructor(RecipeChoice.class, int.class)
                .newInstance(new RecipeChoice.MaterialChoice(Material.PAPER, Material.STICK), 1);
        var options = List.of(standard.newInstance(List.of(predicate), stone),
                standard.newInstance(List.of(crafting), sand), standard.newInstance(List.of(a), stone));
        require(options.subList(0, 2).equals(match.invoke(null, options, Map.of(keyC, 1), world)),
                "A predicate example became a material requirement or preview order changed");
        require(((List<?>) match.invoke(null, options, Map.of(), world)).isEmpty(),
                "Clearing the inputs left a preview behind");
        var mapField = exact.getDeclaringClass().getDeclaredField("choiceMap");
        require(mapField.trySetAccessible() && mapField.get(a) == null && mapField.get(c) == null,
                "Loading, previewing or allocating an exact recipe built its public choice map");
        var getChoices = exact.getDeclaringClass().getMethod("getChoices");
        var exposed = (Map<?, ?>) getChoices.invoke(a);
        require(exposed.equals(Map.of(keyA, 2)) && getChoices.invoke(a) == exposed,
                "Exact ingredient map lost its typed key, required count or reuse");
        try {
            exposed.clear();
            throw new AssertionError("Recipe exposed a mutable choice map");
        } catch (UnsupportedOperationException expectedReadOnly) {
            require(exposed.size() == 1, "Attempted mutation changed a recipe");
        }
        require(first.getAmount() == 6 && other.getAmount() == 6, "Source quantity changed");
    }

    private static void verifyShapelessInputs(ClassLoader loader) throws Exception {
        var convert = Class.forName("net.guizhanss.fastmachines.utils.items.RecipeExtKt", true, loader)
                .getMethod("asFMRecipeChoice", RecipeChoice.class, int.class);
        var consolidate = Class.forName("net.guizhanss.fastmachines.utils.RecipeChoiceExtKt", true, loader)
                .getMethod("consolidate", List.class);
        var key = new NamespacedKey("fixture", "stock");
        var one = new ItemStack(Material.PAPER);
        one.editMeta(meta -> {
            meta.setMaxStackSize(2);
            meta.getPersistentDataContainer().set(key, PersistentDataType.LONG, 1L);
        });
        var two = one.clone();
        two.editMeta(meta -> meta.getPersistentDataContainer().set(key, PersistentDataType.LONG, 2L));
        var a = convert.invoke(null, new RecipeChoice.ExactChoice(one), 1);
        var b = convert.invoke(null, new RecipeChoice.ExactChoice(two), 1);
        var pair = convert.invoke(null, new RecipeChoice.ExactChoice(one.clone()), 2);
        var options = new RecipeChoice.MaterialChoice(Material.PAPER, Material.STICK);
        var reversed = new RecipeChoice.MaterialChoice(Material.STICK, Material.PAPER);
        var either = convert.invoke(null, options, 1);
        var alsoEither = convert.invoke(null, reversed, 1);
        var predicate = Class.forName("net.guizhanss.fastmachines.core.recipes.choices.PredicateChoice", true, loader)
                .getConstructor(RecipeChoice.class, int.class).newInstance(options, 1);

        var slots = List.of(predicate, a, either, b, a, alsoEither, a, predicate);
        var merged = (List<?>) consolidate.invoke(null, slots);
        var both = convert.invoke(null, options, 2);
        require(merged.equals(List.of(pair, a, b, both, predicate, predicate)),
                "Shapeless ingredients lost typed stock, stack limits, groups, or predicate slots");
        require(merged.get(4) == predicate && merged.get(5) == predicate, "Replaced predicate matcher");
        var getChoices = both.getClass().getMethod("getChoices");
        var actual = (Map<?, ?>) getChoices.invoke(merged.get(3));
        var original = (Map<?, ?>) getChoices.invoke(either);
        require(List.copyOf(actual.keySet()).equals(List.copyOf(original.keySet()))
                && original.values().stream().allMatch(Integer.valueOf(1)::equals),
                "Alternative order or source quantities changed");
    }

    private static void verifyShapedInputs(ClassLoader loader) throws Exception {
        class CountingRecipe extends ShapedRecipe {
            int reads;

            CountingRecipe() {
                super(new NamespacedKey("fixture", "stock_choice"), new ItemStack(Material.BOOK));
            }

            @Override
            public Map<Character, RecipeChoice> getChoiceMap() {
                reads++;
                return super.getChoiceMap();
            }
        }
        var grid = new CountingRecipe();
        var item = new ItemStack(Material.PAPER);
        var other = item.clone();
        other.editMeta(meta -> meta.getPersistentDataContainer()
                .set(new NamespacedKey("fixture", "stock"), PersistentDataType.LONG, 83L));
        grid.shape("ABA", " C ", "A B");
        grid.setIngredient('A', item);
        grid.setIngredient('B', other);
        grid.setIngredient('C', item.clone());
        var before = grid.getChoiceMap();
        grid.reads = 0;
        var counter = Class.forName("net.guizhanss.fastmachines.core.recipes.loaders.ShapedInputs", true, loader)
                .getConstructor().newInstance();
        var count = counter.getClass().getMethod("count", ShapedRecipe.class);
        var convert = Class.forName("net.guizhanss.fastmachines.utils.items.RecipeExtKt", true, loader)
                .getMethod("asFMRecipeChoice", RecipeChoice.class, int.class);
        var counts = (List<?>) count.invoke(counter, grid);
        require(grid.reads == 1, "Repeatedly cloned the shaped choice map");
        var expected = List.of(convert.invoke(null, before.get('A'), 4), convert.invoke(null, before.get('B'), 2));
        require(counts.equals(expected), "Shaped inputs lost order, metadata or amounts");
        require(before.equals(grid.getChoiceMap()), "Shaped recipe changed during registration");
        var same = new ShapedRecipe(new NamespacedKey("fixture", "repeat"), new ItemStack(Material.BOOK));
        same.shape("AAA", "A A", "AAA");
        same.setIngredient('A', other);
        var repeated = (List<?>) count.invoke(counter, same);
        require(repeated.equals(List.of(convert.invoke(null, same.getChoiceMap().get('A'), 8))),
                "Repeated shaped ingredient lost a slot or its component data");
        require(counts.equals(expected), "Second grid overwrote a previous recipe");
        require(count.invoke(counter, grid).equals(expected), "Previous counts leaked into the next grid");
    }

    // Ordinary single-choice recipes need a detached item, but no component hash just to register.
    private static void verifySingleChoiceRegistration(ClassLoader loader) throws Exception {
        var source = new ItemStack(Material.PAPER, 3);
        var stock = new NamespacedKey("fixture", "stock");
        source.editMeta(meta -> meta.getPersistentDataContainer().set(stock, PersistentDataType.LONG, 731L));
        var shaped = new ShapedRecipe(new NamespacedKey("fixture", "one_choice"), new ItemStack(Material.BOOK));
        shaped.shape("A");
        shaped.setIngredient('A', source);
        var choice = (RecipeChoice.ExactChoice) shaped.getChoiceMap().get('A');
        var material = new RecipeChoice.MaterialChoice(Material.PAPER);
        var convert = Class.forName("net.guizhanss.fastmachines.utils.items.RecipeExtKt", true, loader)
                .getMethod("asFMRecipeChoice", RecipeChoice.class, int.class);
        var exact = convert.invoke(null, choice, 4);
        var basic = convert.invoke(null, material, 2);
        var getItem = exact.getClass().getMethod("getItem");
        var getAmount = exact.getClass().getMethod("getAmount");
        var key = getItem.invoke(exact);
        var plain = getItem.invoke(basic);
        var initialHash = key.getClass().getDeclaredField("itemHash");
        require(initialHash.trySetAccessible() && initialHash.getInt(key) == 0 && initialHash.getInt(plain) == 0,
                "Eagerly hashed a singleton recipe ingredient");
        var getBase = key.getClass().getMethod("getBaseItem");
        var snapshot = (ItemStack) getBase.invoke(key);
        require(snapshot.getAmount() == 1 && snapshot.isSimilar(source) && source.getAmount() == 3
                && !key.equals(plain) && getAmount.invoke(exact).equals(4) && getAmount.invoke(basic).equals(2),
                "Recipe material, amount or typed identity changed");
        source.editMeta(meta -> meta.getPersistentDataContainer().set(stock, PersistentDataType.LONG, 732L));
        choice.getChoices().getFirst().editMeta(meta ->
                meta.getPersistentDataContainer().set(stock, PersistentDataType.LONG, 733L));
        require(!snapshot.isSimilar(source) && Long.valueOf(731L).equals(
                snapshot.getItemMeta().getPersistentDataContainer().get(stock, PersistentDataType.LONG)),
                "Recipe shared a mutable ingredient");
        var hash = key.hashCode();
        require(hash == snapshot.hashCode() && key.hashCode() == hash, "Deferred hash disagrees with owned snapshot");
    }

    private static void verifyVanillaBatch(ClassLoader loader) throws Exception {
        String pkg = "net.guizhanss.fastmachines.";
        var machine = Class.forName(pkg + "implementation.items.machines.base.BaseFastMachine", true, loader);
        var table = Class.forName(pkg + "implementation.items.machines.vanilla.FastCraftingTable", true, loader);
        var constructor = table.getConstructor(ItemGroup.class, SlimefunItemStack.class, RecipeType.class, ItemStack[].class);
        var group = new ItemGroup(new NamespacedKey("fixture", "grid"), new ItemStack(Material.BOOK));
        var reference = constructor.newInstance(group,
                new SlimefunItemStack("FM_SEPARATE", Material.CRAFTING_TABLE, "Separate"),
                RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[9]);
        var combined = constructor.newInstance(group,
                new SlimefunItemStack("FM_COMBINED", Material.CRAFTING_TABLE, "Combined"),
                RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[9]);
        var vanilla = Class.forName(pkg + "core.recipes.loaders.VanillaRecipeLoader", true, loader);
        var single = vanilla.getConstructor(machine, Class.class, boolean.class);
        var list = machine.getMethod("getRecipes");
        int previous = 0;
        for (var kind : List.of(ShapedRecipe.class, ShapelessRecipe.class)) {
            vanilla.getMethod("load").invoke(single.newInstance(reference, kind, false));
            int current = ((List<?>) list.invoke(reference)).size();
            require(current > previous, "Missing crafting recipes for " + kind);
            previous = current;
        }
        var batch = table.getMethod("getRecipeLoader").invoke(combined);
        batch.getClass().getMethod("load").invoke(batch);
        require(list.invoke(reference).equals(list.invoke(combined)),
                "Combined pass changed ingredients, quantities, outputs or recipe order");

        var furnace = Class.forName(pkg + "implementation.items.machines.vanilla.FastFurnace", true, loader);
        var makeFurnace = furnace.getConstructor(ItemGroup.class, SlimefunItemStack.class, RecipeType.class, ItemStack[].class);
        var separateFurnace = makeFurnace.newInstance(group,
                new SlimefunItemStack("FM_SEPARATE_OVEN", Material.FURNACE, "Separate oven"),
                RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[9]);
        var sharedFurnace = makeFurnace.newInstance(group,
                new SlimefunItemStack("FM_SHARED_OVEN", Material.FURNACE, "Shared oven"),
                RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[9]);
        var sharedTable = constructor.newInstance(group,
                new SlimefunItemStack("FM_SHARED_TABLE", Material.CRAFTING_TABLE, "Shared table"),
                RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[9]);
        vanilla.getMethod("load").invoke(furnace.getMethod("getRecipeLoader").invoke(separateFurnace));
        require(!((List<?>) list.invoke(separateFurnace)).isEmpty(), "Missing cooking recipes");
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.Supplier<java.util.Iterator<org.bukkit.inventory.Recipe>> source = () -> {
            reads.incrementAndGet();
            return Bukkit.getServer().recipeIterator();
        };
        var pass = Class.forName(pkg + "core.recipes.loaders.VanillaRecipeBatch", true, loader);
        var makeBatch = pass.getConstructor(java.util.function.Supplier.class);
        var shared = makeBatch.newInstance(source);
        var load = pass.getMethod("load", machine);
        load.invoke(shared, sharedTable);
        load.invoke(shared, sharedFurnace);
        require(reads.get() == 1, "Second vanilla machine re-read the registry");
        require(list.invoke(sharedTable).equals(list.invoke(reference)), "Shared crafting recipes changed");
        require(list.invoke(sharedFurnace).equals(list.invoke(separateFurnace)), "Shared furnace recipes changed");
        var nextFurnace = makeFurnace.newInstance(group,
                new SlimefunItemStack("FM_NEXT_OVEN", Material.FURNACE, "Next oven"),
                RecipeType.ENHANCED_CRAFTING_TABLE, new ItemStack[9]);
        load.invoke(makeBatch.newInstance(source), nextFurnace);
        require(reads.get() == 2 && list.invoke(nextFurnace).equals(list.invoke(separateFurnace)),
                "Furnace-only registration retained a previous event");
    }

    // The probe compiles without FastMachines or Kotlin so the missing-runtime control stays isolated.
    private static void verifyIngredientIdentity(ClassLoader loader) throws Exception {
        verifyRandomRecipes(loader);
        verifyShapedInputs(loader);
        verifyShapelessInputs(loader);
        verifySingleChoiceRegistration(loader);
        verifyVanillaBatch(loader);
        var wrapper = Class.forName("net.guizhanss.fastmachines.core.items.ItemWrapper", true, loader);
        var companion = wrapper.getField("Companion").get(null);
        var wrap = companion.getClass().getMethod("of", ItemStack.class);
        var matches = Class.forName("net.guizhanss.fastmachines.utils.items.ItemExtKt", true, loader)
                .getMethod("isSimilarTo", wrapper, ItemStack.class, boolean.class);
        var paper = new ItemStack(Material.PAPER, 6);
        paper.editMeta(meta -> {
            meta.displayName(Component.text("Original"));
            meta.lore(java.util.List.of(Component.text("one")));
        });
        var source = paper.clone();
        var plain = wrap.invoke(companion, source);
        int before = plain.hashCode();
        require((boolean) matches.invoke(null, plain, paper, true), "exact component match failed");
        source.editMeta(meta -> meta.getPersistentDataContainer()
                .set(new NamespacedKey("fixture", "stock"), PersistentDataType.LONG, 18L));
        require(before == plain.hashCode() && plain.equals(wrap.invoke(companion, paper)),
                "Source edit changed a wrapped ingredient");
        var metaGetter = wrapper.getMethod("getBaseItemMeta");
        var snapshot = (org.bukkit.inventory.meta.ItemMeta) metaGetter.invoke(plain);
        require(snapshot != null && !snapshot.getPersistentDataContainer().has(new NamespacedKey("fixture", "stock"))
                && snapshot == metaGetter.invoke(plain), "Ingredient metadata did not use its own cached snapshot");
        var changed = paper.clone();
        changed.editMeta(meta -> meta.lore(java.util.List.of(Component.text("two"))));
        require((boolean) matches.invoke(null, plain, changed, false), "optional lore rejected");
        require(!(boolean) matches.invoke(null, plain, changed, true), "strict lore ignored");
        changed.editMeta(meta -> meta.displayName(Component.text("Different")));
        require(!(boolean) matches.invoke(null, plain, changed, false), "vanilla name ignored");

        Slimefun.getItemDataService().setItemData(paper, "FM_PROBE");
        Slimefun.getItemDataService().setItemData(changed, "FM_PROBE");
        var definition = new SlimefunItemStack("FM_PROBE", paper);
        var exactDefinition = wrap.invoke(companion, definition);
        require((boolean) matches.invoke(null, exactDefinition, new ItemStack(definition), true),
                "Bukkit copy of a Slimefun ingredient rejected");
        require((boolean) matches.invoke(null, exactDefinition, ItemStackWrapper.wrap(definition), true),
                "Read-only Slimefun ingredient rejected");
        var tagged = wrap.invoke(companion, paper);
        require((boolean) matches.invoke(null, tagged, changed, false), "same-ID presentation rejected");
        var retagged = changed.clone();
        Slimefun.getItemDataService().setItemData(retagged, "FM_OTHER");
        require(!(boolean) matches.invoke(null, tagged, retagged, false)
                && !(boolean) matches.invoke(null, tagged, ItemStackWrapper.wrap(retagged), false),
                "Different Slimefun ID matched a recipe through the same base material");
        require(!(boolean) matches.invoke(null, tagged, new ItemStack(Material.PAPER), false),
                "Untagged ingredient matched a tagged recipe");
        Slimefun.getItemDataService().setItemData(retagged, "FM_PROBE");
        require((boolean) matches.invoke(null, tagged, retagged, false) && retagged.getAmount() == 6,
                "Ingredient comparison retained a stale ID or edited the stack");
        changed.editMeta(meta -> meta.getPersistentDataContainer()
                .set(new NamespacedKey("fixture", "stock"), PersistentDataType.LONG, 91L));
        require(!(boolean) matches.invoke(null, tagged, changed, false), "stock identity ignored");

        require(!(boolean) matches.invoke(null, tagged, ItemStackWrapper.wrap(changed), false),
                "Read-only view lost typed stock");
        var bundle = new ItemStack(Material.BUNDLE);
        Slimefun.getItemDataService().setItemData(bundle, "FM_CONTAINER");
        bundle.editMeta(BundleMeta.class, meta -> meta.addItem(new ItemStack(Material.DIAMOND)));
        var filled = wrap.invoke(companion, bundle);
        var different = bundle.clone();
        different.editMeta(BundleMeta.class, meta -> meta.addItem(new ItemStack(Material.GOLD_INGOT)));
        require((boolean) matches.invoke(null, filled, bundle, false), "unchanged contents rejected");
        require(!(boolean) matches.invoke(null, filled, different, false), "different contents accepted");
        require(paper.getAmount() == 6 && ((BundleMeta) bundle.getItemMeta()).getItems().size() == 1,
                "matching mutated its input");
    }

    private static void verifyOrigin(Path server, Class<?> type, ClassLoader loader, String key, String artifact,
            Map<String, String> receipt) throws Exception {
        require(type.getClassLoader() == loader, "shared/parent Kotlin provider: " + type.getName());
        require(type.getProtectionDomain().getCodeSource() != null, "missing library code source");
        Path actual = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
        Path expected = server.resolve("libraries/org/jetbrains/kotlin/" + artifact + "/" + KOTLIN_VERSION
                + "/" + artifact + "-" + KOTLIN_VERSION + ".jar").toRealPath();
        require(actual.equals(expected) && Files.isRegularFile(actual), "wrong Kotlin runtime JAR: " + actual);
        receipt.put(key + "_origin", actual.toString());
        receipt.put(key + "_own_loader", "true");
        receipt.put(key + "_sha256", digest(actual));
    }

    private static String digest(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    private static String json(Map<String, String> values) {
        StringBuilder text = new StringBuilder("{\n");
        String separator = "";
        for (Map.Entry<String, String> entry : values.entrySet()) {
            text.append(separator).append("  ").append(quote(entry.getKey())).append(": ")
                    .append(quote(entry.getValue()));
            separator = ",\n";
        }
        return text.append("\n}\n").toString();
    }

    private static String quote(String value) {
        StringBuilder escaped = new StringBuilder("\"");
        for (char character : value.toCharArray()) {
            if (character == '\\' || character == '"') {
                escaped.append('\\').append(character);
            } else if (character < 0x20) {
                escaped.append(String.format("\\u%04x", (int) character));
            } else {
                escaped.append(character);
            }
        }
        return escaped.append('"').toString();
    }
}
