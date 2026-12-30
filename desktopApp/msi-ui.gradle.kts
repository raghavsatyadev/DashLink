import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

/**
 * Customizes Compose Desktop's Windows `.msi` installer via jpackage `--resource-dir` (100%
 * configuration-cache safe):
 * 1. Branded WiX banner (`493x58`) and welcome sidebar (`493x312`) generated from the app's PNG icon.
 * 2. Auto-launches `<AppName>.exe` after interactive install/upgrade (`UILevel > 2`) so the user
 *    lands straight in the app's Material 3 Expressive onboarding / main screen.
 */
abstract class PrepareMsiResourcesTask : DefaultTask() {
  @get:InputFile @get:Optional abstract val iconFile: RegularFileProperty

  @get:OutputDirectory abstract val outputDir: DirectoryProperty

  @TaskAction
  fun generate() {
    val dir = outputDir.get().asFile.apply { mkdirs() }
    val icon = iconFile.orNull?.asFile?.takeIf(File::isFile)
    val bannerFile = dir.resolve("banner.bmp")
    val dialogFile = dir.resolve("dialog.bmp")
    writeBannerBmp(bannerFile, icon)
    writeDialogBmp(dialogFile, icon)
    dir.resolve("main.wxs").writeText(buildMainWxs(xmlEscape(bannerFile.absolutePath), xmlEscape(dialogFile.absolutePath)))
  }

  private fun xmlEscape(s: String): String =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

  private fun writeBannerBmp(dest: File, iconFile: File?) {
    val img = BufferedImage(493, 58, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
    g.color = Color(248, 249, 252)
    g.fillRect(0, 0, 493, 58)
    g.color = Color(99, 102, 241)
    g.fillRect(0, 55, 493, 3)
    iconFile?.let { f ->
      runCatching { ImageIO.read(f) }.getOrNull()?.let { icon ->
        g.drawImage(icon, 443, 9, 40, 40, null)
      }
    }
    g.dispose()
    ImageIO.write(img, "bmp", dest)
  }

  private fun writeDialogBmp(dest: File, iconFile: File?) {
    val img = BufferedImage(493, 312, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
    g.color = Color.WHITE
    g.fillRect(0, 0, 493, 312)
    g.paint = GradientPaint(0f, 0f, Color(24, 28, 48), 164f, 312f, Color(49, 46, 129))
    g.fillRect(0, 0, 164, 312)
    g.color = Color(99, 102, 241)
    g.fillRect(162, 0, 2, 312)
    iconFile?.let { f ->
      runCatching { ImageIO.read(f) }.getOrNull()?.let { icon ->
        g.drawImage(icon, 42, 116, 80, 80, null)
      }
    }
    g.dispose()
    ImageIO.write(img, "bmp", dest)
  }

  private fun buildMainWxs(bannerPath: String, dialogPath: String): String =
    """
<?xml version="1.0" encoding="utf-8"?>
<Wix xmlns="http://schemas.microsoft.com/wix/2006/wi"
     xmlns:util="http://schemas.microsoft.com/wix/UtilExtension">

  <?ifdef JpIsSystemWide ?>
    <?define JpInstallScope="perMachine"?>
  <?else?>
    <?define JpInstallScope="perUser"?>
  <?endif?>

  <?define JpProductLanguage=1033 ?>
  <?define JpInstallerVersion=200 ?>
  <?define JpCompressedMsi=yes ?>

  <?include $(var.JpConfigDir)/overrides.wxi ?>

  <?ifdef JpAllowUpgrades ?>
    <?define JpUpgradeVersionOnlyDetectUpgrade="no"?>
  <?else?>
    <?define JpUpgradeVersionOnlyDetectUpgrade="yes"?>
  <?endif?>
  <?ifdef JpAllowDowngrades ?>
    <?define JpUpgradeVersionOnlyDetectDowngrade="no"?>
  <?else?>
    <?define JpUpgradeVersionOnlyDetectDowngrade="yes"?>
  <?endif?>

  <Product
    Id="$(var.JpProductCode)"
    Name="$(var.JpAppName)"
    Language="$(var.JpProductLanguage)"
    Version="$(var.JpAppVersion)"
    Manufacturer="$(var.JpAppVendor)"
    UpgradeCode="$(var.JpProductUpgradeCode)">

    <Package
      Description="$(var.JpAppDescription)"
      Manufacturer="$(var.JpAppVendor)"
      InstallerVersion="$(var.JpInstallerVersion)"
      Compressed="$(var.JpCompressedMsi)"
      InstallScope="$(var.JpInstallScope)" Platform="x64"
    />

    <Media Id="1" Cabinet="Data.cab" EmbedCab="yes" />

    <WixVariable Id="WixUIBannerBmp" Value="$bannerPath" />
    <WixVariable Id="WixUIDialogBmp" Value="$dialogPath" />

    <Upgrade Id="$(var.JpProductUpgradeCode)">
      <UpgradeVersion
        OnlyDetect="$(var.JpUpgradeVersionOnlyDetectUpgrade)"
        Property="JP_UPGRADABLE_FOUND"
        Maximum="$(var.JpAppVersion)"
        MigrateFeatures="yes"
        IncludeMaximum="$(var.JpUpgradeVersionOnlyDetectUpgrade)" />
      <UpgradeVersion
        OnlyDetect="$(var.JpUpgradeVersionOnlyDetectDowngrade)"
        Property="JP_DOWNGRADABLE_FOUND"
        Minimum="$(var.JpAppVersion)"
        MigrateFeatures="yes"
        IncludeMinimum="$(var.JpUpgradeVersionOnlyDetectDowngrade)" />
    </Upgrade>

    <?ifndef JpAllowUpgrades ?>
    <CustomAction Id="JpDisallowUpgrade" Error="!(loc.DisallowUpgradeErrorMessage)" />
    <?endif?>
    <?ifndef JpAllowDowngrades ?>
    <CustomAction Id="JpDisallowDowngrade" Error="!(loc.DowngradeErrorMessage)" />
    <?endif?>

    <Directory Id="TARGETDIR" Name="SourceDir"/>

    <Feature Id="DefaultFeature" Title="!(loc.MainFeatureTitle)" Level="1">
      <ComponentGroupRef Id="Shortcuts"/>
      <ComponentGroupRef Id="Files"/>
      <ComponentGroupRef Id="FileAssociations"/>
    </Feature>

    <CustomAction Id="JpSetARPINSTALLLOCATION" Property="ARPINSTALLLOCATION" Value="[INSTALLDIR]" />
    <CustomAction Id="JpSetARPCOMMENTS" Property="ARPCOMMENTS" Value="$(var.JpAppDescription)" />
    <CustomAction Id="JpSetARPCONTACT" Property="ARPCONTACT" Value="$(var.JpAppVendor)" />
    <CustomAction Id="JpSetARPSIZE" Property="ARPSIZE" Value="$(var.JpAppSizeKb)" />
    <CustomAction Id="LaunchAppOnFinish"
      Directory="INSTALLDIR"
      ExeCommand="&quot;[INSTALLDIR]$(var.JpAppName).exe&quot;"
      Execute="immediate"
      Impersonate="yes"
      Return="asyncNoWait" />

    <?ifdef JpHelpURL ?>
      <CustomAction Id="JpSetARPHELPLINK" Property="ARPHELPLINK" Value="$(var.JpHelpURL)" />
    <?endif?>

    <?ifdef JpAboutURL ?>
      <CustomAction Id="JpSetARPURLINFOABOUT" Property="ARPURLINFOABOUT" Value="$(var.JpAboutURL)" />
    <?endif?>

    <?ifdef JpUpdateURL ?>
      <CustomAction Id="JpSetARPURLUPDATEINFO" Property="ARPURLUPDATEINFO" Value="$(var.JpUpdateURL)" />
    <?endif?>

    <?ifdef JpIcon ?>
    <Property Id="ARPPRODUCTICON" Value="JpARPPRODUCTICON"/>
    <Icon Id="JpARPPRODUCTICON" SourceFile="$(var.JpIcon)"/>
    <?endif?>

    <UIRef Id="JpUI"/>

    <InstallExecuteSequence>
      <Custom Action="JpSetARPINSTALLLOCATION" After="CostFinalize">Not Installed</Custom>
      <Custom Action="JpSetARPCOMMENTS" After="CostFinalize">Not Installed</Custom>
      <Custom Action="JpSetARPCONTACT" After="CostFinalize">Not Installed</Custom>
      <Custom Action="JpSetARPSIZE" After="CostFinalize">Not Installed</Custom>
      <?ifdef JpHelpURL ?>
        <Custom Action="JpSetARPHELPLINK" After="CostFinalize">Not Installed</Custom>
      <?endif?>
      <?ifdef JpAboutURL ?>
        <Custom Action="JpSetARPURLINFOABOUT" After="CostFinalize">Not Installed</Custom>
      <?endif?>
      <?ifdef JpUpdateURL ?>
        <Custom Action="JpSetARPURLUPDATEINFO" After="CostFinalize">Not Installed</Custom>
      <?endif?>

      <?ifndef JpAllowUpgrades ?>
      <Custom Action="JpDisallowUpgrade" After="FindRelatedProducts">JP_UPGRADABLE_FOUND</Custom>
      <?endif?>
      <?ifndef JpAllowDowngrades ?>
      <Custom Action="JpDisallowDowngrade" After="FindRelatedProducts">JP_DOWNGRADABLE_FOUND</Custom>
      <?endif?>
      <RemoveExistingProducts Before="CostInitialize"/>
      <Custom Action="LaunchAppOnFinish" After="InstallFinalize">NOT REMOVE="ALL" AND UILevel &gt; 2</Custom>
    </InstallExecuteSequence>

  </Product>
</Wix>
"""
      .trimIndent()
}

val resolvedMsiIcon =
  (project.extensions.extraProperties.properties["msiIconPng"] as? File)
    ?: listOf(
        "icons/app.png",
        "icons/icon.png",
        "src/main/resources/app_icon.png",
        "src/main/resources/icon.png",
        "msix/Assets/Square150x150Logo.png",
      )
      .map(project::file)
      .firstOrNull(File::isFile)

val prepareMsiResources =
  tasks.register<PrepareMsiResourcesTask>("prepareMsiResources") {
    outputDir.set(layout.buildDirectory.dir("msi-resources"))
    if (resolvedMsiIcon != null) {
      iconFile.set(resolvedMsiIcon)
    }
  }

val msiResDirPath = layout.buildDirectory.dir("msi-resources").get().asFile.absolutePath

tasks.configureEach {
  if (name == "packageMsi" || name == "packageReleaseMsi") {
    dependsOn(prepareMsiResources)
    @Suppress("UNCHECKED_CAST")
    val freeArgs =
      runCatching { this::class.java.getMethod("getFreeArgs").invoke(this) as? ListProperty<String> }
        .getOrNull()
    freeArgs?.addAll("--resource-dir", msiResDirPath)
  }
}
