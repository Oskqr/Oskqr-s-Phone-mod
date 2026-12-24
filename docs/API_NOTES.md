# Minecraft 26.2 API notes (read this if the build fails)

I could not compile this mod against the real game from where I wrote it, so I checked every call I could against
two sources, and listed the rest as assumptions.

## Checked against real 26.2 code
Sources: Fabric API's source at tag `0.161.2+26.2`, and the method references inside the original jar's bytecode
(used only to look up names, not copied).

- `Screen.extractRenderState(GuiGraphicsExtractor, int, int, float)`, `mouseClicked(MouseButtonEvent, boolean)`,
  `keyPressed(KeyEvent)`, `charTyped(CharacterEvent)`, `mouseScrolled(double, double, double, double)`
- `GuiGraphicsExtractor`: `text(Font, String, x, y, color[, shadow])`, `fill`, `blit(RenderPipeline, Identifier, x, y, u, v, w, h, texW, texH)`,
  `pose()` (`pushMatrix`, `popMatrix`, `translate(float,float)`, `scale(float)`), `enableScissor`
- `KeyEvent.key()`, `MouseButtonEvent.button()/x()/y()`, `CharacterEvent.codepointAsString()/isAllowedChatCharacter()`
- `Minecraft.gui.setScreen(...)`, `Minecraft.gui.screen()`, `gui.hud.getChat().addClientSystemMessage(...)`, `Minecraft.services().sessionService()`,
  `Minecraft.getUser()` with `getName/getAccessToken/getProfileId`, `MinecraftSessionService.joinServer(UUID, String, String)`
- `Screenshot.takeScreenshot(RenderTarget, int, Consumer<NativeImage>)`, `gameRenderer.mainRenderTarget()`
- `NativeImage(int,int,boolean)`, `getPixel`, `setPixel`, `close`; `DynamicTexture(Supplier<String>, NativeImage)`; `TextureManager.register(Identifier, AbstractTexture)`
- `KeyMapping(String, InputConstants.Type, int, KeyMapping.Category)`, `KeyMapping.Category.register(Identifier)`, `KeyMappingHelper.registerKeyMapping`
- `ResourceKey.identifier()`, `Holder.unwrapKey()`, `ClientLevel.getDefaultClockTime()`, `Item.Properties.setId(...)`,
  `Item.use(Level, Player, InteractionHand)` returning `InteractionResult`, `Level.isClientSide()`,
  `CreativeModeTabEvents.modifyOutputEvent(...)`, `RenderPipelines.GUI_TEXTURED`

## Assumed (long-standing names I could not confirm in the 26.2 sources)
If the compiler complains, it will most likely be one of these. Each is a one-line fix.

| Call | Where | If it fails |
|---|---|---|
| `GuiGraphicsExtractor.disableScissor()` | PhoneScreen, MessagesApp | check the method that pairs with `enableScissor` |
| `Screen.isPauseScreen()` / `removed()` / `onClose()` | PhoneScreen | remove the `@Override` or rename |
| `KeyboardHandler.getClipboard()` | TextField | pasting; delete the paste branch |
| `Minecraft.hasControlDown()` | TextField | same |
| `Font.lineHeight` (field) | Ui | use 9 |
| `Player.getInventory().getContainerSize()/getItem(i)`, `ItemStack.is(Item)` | HandsetClient | any inventory scan |
| `ClientLifecycleEvents.CLIENT_STOPPING` | HandsetClient | use `ClientLifecycleEvents`'s stop event name |
| `Options.getCameraType()/setCameraType()`, `CameraType.THIRD_PERSON_FRONT` | CaptureService | selfie photos only |
| `Entity.getX()/getZ()` | CompassApp | use position() |
| `NativeImage.getPixel/setPixel` colour order (assumed ARGB) | CaptureService, ImageTexture | if photos look red/blue swapped, swap channels |
| `DynamicTexture` uploads in its constructor | ImageTexture | if images are black, call the texture's upload method after creating it |
| `TextureManager.register` replacing a texture under the same id | ImageTexture | if the GPU memory grows, release the old id explicitly |

## Things that are visual guesses
- The held-phone model's `firstperson_righthand` transform in `assets/handset/models/item/phone.json`. Adjust translation/rotation until it sits right in your hand.

## Added with group calls and selfie video
Nothing new from the Minecraft API beyond what is listed above: group calls are all in this mod's own network code, and the
video selfie reuses `Options.setCameraType(CameraType.THIRD_PERSON_FRONT)` (the same call the photo selfie uses).
