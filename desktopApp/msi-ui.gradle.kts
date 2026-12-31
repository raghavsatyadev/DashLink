import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

/**
 * Configures Compose Desktop's Windows `.msi` installer via jpackage `--resource-dir` (100%
 * configuration-cache safe):
 * 1. `LIMITUI = 1`: skips the legacy Win32 Welcome/Next/Finish wizard and shows only a compact
 *    native install progress bar on double-click.
 * 2. Auto-launches `<AppName>.exe` after interactive install/upgrade (`UILevel > 2`) straight into
 *    the app's Material 3 Expressive onboarding / main screen.
 */
abstract class PrepareMsiResourcesTask : DefaultTask() {
  @get:OutputDirectory abstract val outputDir: DirectoryProperty

  @TaskAction
  fun generate() {
    val dir = outputDir.get().asFile.apply { mkdirs() }
    dir.resolve("main.wxs").writeText(MAIN_WXS)
  }

  private companion object {
    val MAIN_WXS =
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

          <!-- Skip legacy Win32 wizard dialogs; show compact progress bar only (UILevel = 3). -->
          <Property Id="LIMITUI" Value="1" />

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

          <Binary Id="JpCaDll" SourceFile="wixhelper.dll"/>

          <CustomAction Id="JpFindRelatedProducts" BinaryKey="JpCaDll" DllEntry="FindRelatedProductsEx" />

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
            <Custom Action="JpDisallowUpgrade" After="JpFindRelatedProducts">JP_UPGRADABLE_FOUND</Custom>
            <?endif?>
            <?ifndef JpAllowDowngrades ?>
            <Custom Action="JpDisallowDowngrade" After="JpFindRelatedProducts">JP_DOWNGRADABLE_FOUND</Custom>
            <?endif?>
            <RemoveExistingProducts Before="CostInitialize"/>
            <Custom Action="JpFindRelatedProducts" After="FindRelatedProducts"/>
            <Custom Action="LaunchAppOnFinish" After="InstallFinalize">NOT REMOVE="ALL" AND UILevel &gt; 2</Custom>
          </InstallExecuteSequence>

          <InstallUISequence>
            <Custom Action="JpFindRelatedProducts" After="FindRelatedProducts"/>
          </InstallUISequence>

        </Product>
      </Wix>
      """
        .trimIndent()
  }
}

val prepareMsiResources =
  tasks.register<PrepareMsiResourcesTask>("prepareMsiResources") {
    outputDir.set(layout.buildDirectory.dir("msi-resources"))
  }

val msiResDirPath = layout.buildDirectory.dir("msi-resources").get().asFile.absolutePath

tasks.configureEach {
  if (name == "packageMsi" || name == "packageReleaseMsi") {
    dependsOn(prepareMsiResources)
    @Suppress("UNCHECKED_CAST")
    val freeArgs = runCatching {
      this::class.java.getMethod("getFreeArgs").invoke(this) as? ListProperty<String>
    }.getOrNull()
    freeArgs?.addAll("--resource-dir", msiResDirPath)
  }
}
