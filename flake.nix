{
  description = "FolderSpan - Manage local and remote files and share across devices (standard open-source edition)";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
  };

  outputs =
    { self, nixpkgs }:
    let
      systems = [
        "x86_64-linux"
        "aarch64-linux"
      ];
      forAllSystems =
        f:
        nixpkgs.lib.genAttrs systems (
          system:
          f {
            inherit system;
            pkgs = nixpkgs.legacyPackages.${system};
          }
        );
    in
    {
      packages = forAllSystems (
        { pkgs, ... }:
        let
          folderspan = pkgs.callPackage ./packaging/nix/package.nix { };
        in
        {
          inherit folderspan;
          default = folderspan;
        }
      );

      apps = forAllSystems (
        { system, ... }:
        let
          pkg = self.packages.${system}.folderspan;
          app = {
            type = "app";
            program = "${pkg}/bin/folderspan";
            meta = {
              inherit (pkg.meta) description;
            };
          };
        in
        {
          folderspan = app;
          default = app;
        }
      );

      overlays.default = final: _prev: {
        folderspan = final.callPackage ./packaging/nix/package.nix { };
      };
    };
}
