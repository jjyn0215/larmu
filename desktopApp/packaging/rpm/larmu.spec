# Larmu rpm (docs/m10-linux-plan.md 6.1), built by :desktopApp:packageRpm from the files of the .deb (fixDebDepends' tree, so
# both packages carry the same app). Defined by the task: larmu_version, larmu_release, larmu_root (the staged tree) and
# larmu_private_libs (a regex of the bundled runtime's own libraries, which are never asked of the system).
Name:           larmu
Version:        %{larmu_version}
Release:        %{larmu_release}
Summary:        Larmu alarms
License:        LicenseRef-Larmu AND GPL-2.0-only WITH Classpath-exception-2.0 AND Apache-2.0 AND MIT AND OFL-1.1
URL:            https://larmu.app
Vendor:         Larmu
Packager:       Larmu <noreply@larmu.app>
BuildArch:      x86_64
# The system libraries come from the ELF files themselves (sonames such as libasound.so.2()(64bit)): the same names on Fedora,
# RHEL and openSUSE, unlike the .deb's package names. xdg-open opens the browser and the policies.
Requires:       xdg-utils
# i18n S1/S2: Japanese and Chinese body text is set in the system's font (the .deb recommends fonts-noto-cjk). Fedora names it
# google-noto-sans-cjk-fonts (variable: -vf-); a weak dependency, installed by default and skippable.
Recommends:     (google-noto-sans-cjk-fonts or google-noto-sans-cjk-vf-fonts)

# The runtime is jlink's and the app jpackage's: nothing to strip, compile or split out, and no /usr/lib/.build-id links (two
# such apps would carry the same JDK files).
%global debug_package %{nil}
%global __os_install_post %{nil}
%global _build_id_links none
# Nothing under /opt/larmu is offered to other packages; what the bundled libraries need of each other stays inside.
%global __provides_exclude_from ^/opt/larmu/.*$
%global __requires_exclude ^(%{larmu_private_libs})[(]
%global _binary_payload w19.zstdio

%description
Alarms that ring on time, with your group.

%prep

%build

%install
cp -a %{larmu_root}/. %{buildroot}/
find %{buildroot} -type d -exec chmod 0755 {} +
find %{buildroot} -type f -exec chmod u+rw,go+r,go-w {} +
find %{buildroot} -type f -perm -u+x -exec chmod go+x {} +

%post
# Adds the Larmu dnf repository once per installation (Chrome's way): the mark says it was done, so a repository the person
# deleted stays deleted on upgrades; one set up by hand under another name is left alone. Never fails the transaction.
repo=/etc/yum.repos.d/larmu.repo
mark=/var/lib/larmu/repo-added
if [ ! -e "$mark" ]; then
    added=yes
    if ! grep -qs 'larmu[.]app/rpm' /etc/yum.repos.d/*.repo; then
        umask 022
        cat > "$repo.tmp" <<'EOF' && mv -f "$repo.tmp" "$repo" || added=no
# Added by the larmu package: Larmu updates through dnf. Removed with the package. Delete this file to stop them; an upgrade
# does not add it again.
[larmu]
name=Larmu
baseurl=https://larmu.app/rpm
enabled=1
gpgcheck=1
repo_gpgcheck=1
gpgkey=file:///etc/pki/rpm-gpg/RPM-GPG-KEY-larmu
metadata_expire=1d
EOF
    fi
    if [ "$added" = yes ]; then
        mkdir -p /var/lib/larmu && : > "$mark"
    else
        echo "larmu: could not add the dnf repository ($repo)" >&2
    fi
fi
exit 0

%postun
# Erased (not upgraded): the repository goes with the package.
if [ "$1" -eq 0 ]; then
    rm -f /etc/yum.repos.d/larmu.repo /etc/yum.repos.d/larmu.repo.tmp /var/lib/larmu/repo-added
    rmdir /var/lib/larmu 2>/dev/null || :
fi
exit 0

%files
%defattr(-,root,root,0755)
/opt/larmu
/usr/share/applications/app.larmu.desktop
/usr/share/icons/hicolor/*/apps/app.larmu.*
%dir /usr/share/doc/larmu
%doc /usr/share/doc/larmu/copyright
%attr(0644,root,root) /etc/pki/rpm-gpg/RPM-GPG-KEY-larmu
