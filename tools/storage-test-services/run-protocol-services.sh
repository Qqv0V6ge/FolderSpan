#!/bin/bash
# Disposable, loopback-only real protocol servers for integration tests.
set -euo pipefail
: "${FSP_TEST_PASSWORD:?Set a disposable test password}"
: "${FSP_FTP_PORT:?Set FTP control port}"
: "${FSP_FTP_PASV_MIN:?Set first passive port}"
: "${FSP_FTP_PASV_MAX:?Set last passive port}"
: "${FSP_SFTP_PORT:?Set SFTP port}"
: "${FSP_SMB_PORT:?Set SMB port}"
: "${FSP_WEBDAV_PORT:?Set WebDAV port}"
for port in "$FSP_FTP_PORT" "$FSP_FTP_PASV_MIN" "$FSP_FTP_PASV_MAX" "$FSP_SFTP_PORT" "$FSP_SMB_PORT" "$FSP_WEBDAV_PORT"; do
    [[ "$port" =~ ^[0-9]+$ && "$port" -ge 1024 && "$port" -le 65535 ]] || exit 64
done
[[ "$FSP_FTP_PASV_MIN" -le "$FSP_FTP_PASV_MAX" ]] || exit 64
[[ "$FSP_TEST_PASSWORD" != *$'\n'* && "$FSP_TEST_PASSWORD" != *:* ]] || exit 64

mkdir -p /run/sshd /run/samba /run/apache2 /run/lock/apache2 /srv/sftp/data /var/lib/dav
rm -f /run/apache2/apache2.pid /run/samba/smbd.pid /run/sshd-test.pid
id acceptance >/dev/null 2>&1 || useradd --no-create-home --home-dir /srv/sftp/data --shell /bin/bash --gid www-data acceptance
printf 'acceptance:%s\n' "$FSP_TEST_PASSWORD" | chpasswd
printf '%s\n%s\n' "$FSP_TEST_PASSWORD" "$FSP_TEST_PASSWORD" | smbpasswd -s -a acceptance >/dev/null
printf '%s\n' "$FSP_TEST_PASSWORD" | htpasswd -i -c -B /run/dav.htpasswd acceptance >/dev/null
chown root:www-data /run/dav.htpasswd
chmod 0640 /run/dav.htpasswd
chown root:root /srv/sftp
chmod 0755 /srv/sftp
chown acceptance:www-data /srv/sftp/data /var/lib/dav
chmod 2770 /srv/sftp/data /var/lib/dav
printf 'FolderSpan isolated protocol fixture\n' > /srv/sftp/data/ordinary.txt
chown acceptance:www-data /srv/sftp/data/ordinary.txt
chmod 0660 /srv/sftp/data/ordinary.txt

if [[ -n "${FSP_TEST_SFTP_AUTHORIZED_KEY:-}" ]]; then
    printf '%s\n' "$FSP_TEST_SFTP_AUTHORIZED_KEY" > /run/sshd-acceptance-authorized_keys
    chown root:root /run/sshd-acceptance-authorized_keys
    chmod 0644 /run/sshd-acceptance-authorized_keys
fi
ssh-keygen -A >/dev/null
cat > /run/sshd-test.conf <<EOF
Port $FSP_SFTP_PORT
ListenAddress 127.0.0.1
PidFile /run/sshd-test.pid
HostKey /etc/ssh/ssh_host_ed25519_key
HostKey /etc/ssh/ssh_host_rsa_key
PasswordAuthentication yes
AuthorizedKeysFile /run/sshd-acceptance-authorized_keys
KbdInteractiveAuthentication no
UsePAM no
PermitRootLogin no
AllowUsers acceptance
Subsystem sftp internal-sftp
Match User acceptance
    ChrootDirectory /srv/sftp
    ForceCommand internal-sftp -u 0002 -d /data
    AllowTcpForwarding no
    X11Forwarding no
EOF
openssl req -x509 -newkey rsa:2048 -nodes -days 3 \
    -subj '/CN=localhost' -addext 'subjectAltName=IP:127.0.0.1,DNS:localhost' \
    -keyout /run/ftps.key -out /run/ftps.crt >/dev/null 2>&1
chmod 0600 /run/ftps.key
cat > /run/vsftpd-test.conf <<EOF
listen=YES
listen_ipv6=NO
listen_address=127.0.0.1
listen_port=$FSP_FTP_PORT
background=NO
anonymous_enable=NO
local_enable=YES
write_enable=YES
local_umask=0002
local_root=/srv/sftp/data
chroot_local_user=YES
allow_writeable_chroot=YES
pam_service_name=vsftpd
secure_chroot_dir=/var/run/vsftpd/empty
pasv_enable=YES
pasv_address=127.0.0.1
pasv_min_port=$FSP_FTP_PASV_MIN
pasv_max_port=$FSP_FTP_PASV_MAX
port_enable=YES
connect_from_port_20=NO
ssl_enable=YES
force_local_logins_ssl=NO
force_local_data_ssl=NO
require_ssl_reuse=NO
rsa_cert_file=/run/ftps.crt
rsa_private_key_file=/run/ftps.key
ssl_sslv2=NO
ssl_sslv3=NO
ssl_tlsv1=NO
utf8_filesystem=YES
seccomp_sandbox=NO
EOF
mkdir -p /var/run/vsftpd/empty
cat > /run/smb-test.conf <<EOF
[global]
    server role = standalone server
    security = user
    map to guest = never
    interfaces = lo
    bind interfaces only = yes
    smb ports = $FSP_SMB_PORT
    server min protocol = SMB2
    server max protocol = SMB3
    disable netbios = yes
    load printers = no
    printing = bsd
    printcap name = /dev/null
    log level = 0
[test]
    path = /srv/sftp/data
    read only = no
    valid users = acceptance
    force user = acceptance
    force group = www-data
    create mask = 0660
    directory mask = 2770
EOF
a2enmod dav dav_fs auth_basic authn_file >/dev/null
a2dissite 000-default >/dev/null
printf 'Listen 127.0.0.1:%s\n' "$FSP_WEBDAV_PORT" > /etc/apache2/ports.conf
cat > /etc/apache2/sites-enabled/fixture.conf <<EOF
ServerName localhost
DavLockDB /var/lib/dav/lock
<VirtualHost 127.0.0.1:$FSP_WEBDAV_PORT>
    DocumentRoot /srv/sftp/data
    <Directory /srv/sftp/data>
        DAV On
        Options Indexes
        AllowOverride None
        AuthType Basic
        AuthName "FolderSpan disposable fixture"
        AuthUserFile /run/dav.htpasswd
        Require valid-user
    </Directory>
    ErrorLog /proc/self/fd/2
    CustomLog /dev/null common
</VirtualHost>
EOF
/usr/sbin/sshd -t -f /run/sshd-test.conf
testparm --suppress-prompt /run/smb-test.conf >/dev/null
set +u
. /etc/apache2/envvars
set -u
apache2 -t
pids=()
cleanup() {
    trap - EXIT INT TERM
    if [[ ${#pids[@]} -gt 0 ]]; then
        kill "${pids[@]}" 2>/dev/null || true
        wait "${pids[@]}" 2>/dev/null || true
    fi
}
trap cleanup EXIT INT TERM
/usr/sbin/sshd -D -e -f /run/sshd-test.conf > /run/sshd-test.log 2>&1 &
pids+=("$!")
/usr/sbin/vsftpd /run/vsftpd-test.conf > /run/vsftpd-test.log 2>&1 0>&1 &
pids+=("$!")
/usr/sbin/smbd --foreground --no-process-group --configfile=/run/smb-test.conf > /run/smbd-test.log 2>&1 &
pids+=("$!")
apache2 -DFOREGROUND > /run/apache-test.log 2>&1 &
pids+=("$!")
status=0
wait -n -p finished "${pids[@]}" || status=$?
for index in "${!pids[@]}"; do
    if [[ "${pids[$index]}" == "${finished:-}" ]]; then
        services=(sshd vsftpd smbd apache)
        printf 'Protocol service %s exited (%s)\n' "${services[$index]}" "$status" >&2
    fi
done
for log in /run/sshd-test.log /run/vsftpd-test.log /run/smbd-test.log /run/apache-test.log; do
    tail -n 10 "$log" >&2
done
exit "$status"
