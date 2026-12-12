
package com.tienda.perfumes.service;

import com.tienda.perfumes.dto.RegistroRequest;
import com.tienda.perfumes.dto.ReglasUsuario;
import com.tienda.perfumes.dto.UsuarioAdminRequest;
import com.tienda.perfumes.exception.ConflictoException;
import com.tienda.perfumes.exception.RecursoNoEncontradoException;
import com.tienda.perfumes.model.Usuario;
import com.tienda.perfumes.repository.PedidoRepository;
import com.tienda.perfumes.repository.UsuarioRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class UsuarioService {

    public static final String ROL_CLIENTE = "cliente";
    public static final String ROL_VENDEDOR = "vendedor";

    // Roles que el administrador puede asignar desde el panel.
    // El rol "admin" NO está aquí: los administradores viven en su propia tabla.
    public static final Set<String> ROLES_GESTIONABLES = Set.of(ROL_CLIENTE, ROL_VENDEDOR);

    private final UsuarioRepository usuarioRepository;
    private final PedidoRepository pedidoRepository;
    private final BCryptPasswordEncoder passwordEncoder =
            new BCryptPasswordEncoder();

    public UsuarioService(UsuarioRepository usuarioRepository,
                          PedidoRepository pedidoRepository) {
        this.usuarioRepository = usuarioRepository;
        this.pedidoRepository = pedidoRepository;
    }

    // ---------- Registro y login ----------

    // Registro público desde la tienda
    @Transactional
    public Usuario registrar(RegistroRequest datos) {
        Usuario nuevo = new Usuario();
        nuevo.setRut(datos.rut());
        nuevo.setCorreo(datos.correo());
        nuevo.setNombre(datos.nombre());
        nuevo.setApellido(datos.apellido());
        nuevo.setFechaNac(datos.fechaNac());
        nuevo.setRegion(datos.region());
        nuevo.setComuna(datos.comuna());
        nuevo.setDireccion(datos.direccion());
        return registrarCliente(nuevo, datos.pass());
    }

    // Registrar un nuevo cliente (todas las cuentas públicas son clientes)
    @Transactional
    public Usuario registrarCliente(Usuario datos, String contrasena) {
        return registrarConRol(datos, contrasena, ROL_CLIENTE);
    }

    // Crear una cuenta con el rol indicado (cliente o vendedor)
    private Usuario registrarConRol(Usuario datos, String contrasena, String rol) {

        if (datos == null ||
                datos.getCorreo() == null ||
                datos.getCorreo().isBlank() ||
                datos.getRut() == null ||
                datos.getRut().isBlank() ||
                contrasena == null ||
                contrasena.isBlank()) {
            throw new IllegalArgumentException(
                    "Correo, RUT y contraseña son obligatorios."
            );
        }

        validarLargoContrasena(contrasena);

        String correo = normalizarCorreo(datos.getCorreo());
        String rut = normalizarRut(datos.getRut());

        // Validar correo duplicado
        if (usuarioRepository.existsByCorreo(correo)) {
            throw new ConflictoException("El correo ya está registrado.");
        }

        // Validar RUT duplicado
        if (usuarioRepository.existsByRut(rut)) {
            throw new ConflictoException("El RUT ya está registrado.");
        }

        Usuario nuevo = new Usuario();

        nuevo.setRut(rut);
        nuevo.setCorreo(correo);
        nuevo.setNombre(recortar(datos.getNombre()));
        nuevo.setApellido(recortar(datos.getApellido()));
        nuevo.setFechaNac(datos.getFechaNac());
        nuevo.setRegion(datos.getRegion());
        nuevo.setComuna(datos.getComuna());
        nuevo.setDireccion(recortar(datos.getDireccion()));

        nuevo.setRol(rol);

        // Guardar la contraseña protegida, nunca en texto plano
        nuevo.setPasswordHash(passwordEncoder.encode(contrasena));

        return usuarioRepository.save(nuevo);
    }

    // Se llama solo después de verificar el token firmado de Google.
    @Transactional
    public Usuario registrarConGoogle(String correoVerificado, String googleSub,
                                      String nombre, String apellido) {
        String correo = normalizarCorreo(correoVerificado);
        if (usuarioRepository.existsByCorreo(correo)
                || usuarioRepository.findByGoogleSub(googleSub).isPresent()) {
            throw new ConflictoException("La cuenta ya existe. Vuelve a iniciar sesión con Google.");
        }
        Usuario nuevo = new Usuario();
        nuevo.setCorreo(correo);
        nuevo.setGoogleSub(googleSub);
        nuevo.setNombre(recortar(nombre));
        nuevo.setApellido(recortar(apellido));
        nuevo.setRol(ROL_CLIENTE);
        // RUN y datos de envío permanecen NULL: no se inventan datos personales.
        // El hash aleatorio no se entrega a nadie; la cuenta entra mediante Google.
        nuevo.setPasswordHash(passwordEncoder.encode(UUID.randomUUID().toString()));
        return usuarioRepository.save(nuevo);
    }

    // Validar las credenciales para iniciar sesión
    @Transactional(readOnly = true)
    public Optional<Usuario> autenticar(String correo, String contrasena) {

        if (correo == null || contrasena == null) {
            return Optional.empty();
        }

        return usuarioRepository
                .findByCorreo(normalizarCorreo(correo))
                .filter(usuario ->
                        passwordEncoder.matches(contrasena, usuario.getPasswordHash())
                );
    }

    // Buscar un usuario por correo
    @Transactional(readOnly = true)
    public Optional<Usuario> obtenerPorCorreo(String correo) {
        if (correo == null) {
            return Optional.empty();
        }
        return usuarioRepository.findByCorreo(normalizarCorreo(correo));
    }

    // Contar los clientes registrados en MySQL
    @Transactional(readOnly = true)
    public long contarClientes() {
        return usuarioRepository.countByRol(ROL_CLIENTE);
    }

    // ---------- Gestión de usuarios desde el panel admin ----------
    // El administrador gestiona clientes y vendedores (nunca otros administradores).

    @Transactional(readOnly = true)
    public List<Usuario> listarUsuariosGestionables() {
        return usuarioRepository.findAll().stream()
                .filter(u -> esGestionable(u.getRol()))
                .toList();
    }

    @Transactional
    public Usuario crearUsuario(UsuarioAdminRequest datos) {
        String rol = normalizarRol(datos.rol());
        validarCorreoManual(normalizarCorreo(datos.correo()));
        if (datos.nombre() == null || datos.nombre().isBlank()
                || datos.apellido() == null || datos.apellido().isBlank()) {
            throw new IllegalArgumentException("Nombre y apellido son obligatorios.");
        }

        if (datos.pass() == null || datos.pass().isBlank()) {
            throw new IllegalArgumentException("La contraseña es obligatoria para un usuario nuevo.");
        }

        Usuario nuevo = new Usuario();
        nuevo.setRut(datos.rut());
        nuevo.setCorreo(datos.correo());
        nuevo.setNombre(datos.nombre());
        nuevo.setApellido(datos.apellido());
        nuevo.setFechaNac(datos.fechaNac());
        nuevo.setRegion(datos.region());
        nuevo.setComuna(datos.comuna());
        nuevo.setDireccion(datos.direccion());

        return registrarConRol(nuevo, datos.pass(), rol);
    }

    @Transactional
    public Usuario actualizarUsuario(String correoOriginal, UsuarioAdminRequest datos) {
        String rol = normalizarRol(datos.rol());
        Usuario usuario = buscarGestionable(correoOriginal);

        String nuevoCorreo = normalizarCorreo(datos.correo());
        String nuevoRut = normalizarRut(datos.rut());
        if (nuevoRut != null && nuevoRut.isBlank()) nuevoRut = null;
        if (nuevoRut == null && usuario.getRut() != null && !usuario.getRut().isBlank()) {
            throw new IllegalArgumentException("El RUN es obligatorio para esta cuenta.");
        }
        if (!nuevoCorreo.equals(usuario.getCorreo())) validarCorreoManual(nuevoCorreo);
        if ((datos.nombre() == null || datos.nombre().isBlank())
                && usuario.getNombre() != null && !usuario.getNombre().isBlank()) {
            throw new IllegalArgumentException("El nombre es obligatorio.");
        }
        if ((datos.apellido() == null || datos.apellido().isBlank())
                && usuario.getApellido() != null && !usuario.getApellido().isBlank()) {
            throw new IllegalArgumentException("El apellido es obligatorio.");
        }

        if (!nuevoCorreo.equals(usuario.getCorreo()) && usuarioRepository.existsByCorreo(nuevoCorreo)) {
            throw new ConflictoException("Ese correo ya está en uso.");
        }
        if (nuevoRut != null && !nuevoRut.equals(usuario.getRut()) && usuarioRepository.existsByRut(nuevoRut)) {
            throw new ConflictoException("Ese RUN ya está en uso.");
        }

        usuario.setCorreo(nuevoCorreo);
        usuario.setRut(nuevoRut);
        usuario.setNombre(recortar(datos.nombre()));
        usuario.setApellido(recortar(datos.apellido()));
        usuario.setFechaNac(datos.fechaNac());
        usuario.setRegion(datos.region());
        usuario.setComuna(datos.comuna());
        usuario.setDireccion(recortar(datos.direccion()));
        usuario.setRol(rol);

        // Contraseña vacía = se conserva la actual
        if (datos.pass() != null && !datos.pass().isBlank()) {
            validarLargoContrasena(datos.pass());
            usuario.setPasswordHash(passwordEncoder.encode(datos.pass()));
        }

        return usuarioRepository.save(usuario);
    }

    @Transactional
    public void eliminarUsuario(String correo) {
        Usuario usuario = buscarGestionable(correo);

        // No borrar usuarios con pedidos: sus boletas deben conservarse
        if (!pedidoRepository.findByUsuarioId(usuario.getId()).isEmpty()) {
            throw new ConflictoException("Este usuario tiene pedidos. No se puede eliminar.");
        }

        usuarioRepository.delete(usuario);
    }

    // ---------- Reglas internas ----------

    private Usuario buscarGestionable(String correo) {
        return usuarioRepository.findByCorreo(normalizarCorreo(correo))
                .filter(u -> esGestionable(u.getRol()))
                .orElseThrow(() -> new RecursoNoEncontradoException("Usuario no encontrado."));
    }

    private boolean esGestionable(String rol) {
        return rol != null && ROLES_GESTIONABLES.contains(rol.toLowerCase(Locale.ROOT));
    }

    // Rol vacío = cliente. Solo se aceptan "cliente" o "vendedor".
    private String normalizarRol(String rol) {
        if (rol == null || rol.isBlank()) {
            return ROL_CLIENTE;
        }
        String limpio = rol.trim().toLowerCase(Locale.ROOT);
        if (!ROLES_GESTIONABLES.contains(limpio)) {
            throw new IllegalArgumentException(
                    "Rol no permitido. Desde el panel solo se pueden asignar los roles cliente o vendedor.");
        }
        return limpio;
    }

    private void validarLargoContrasena(String contrasena) {
        if (contrasena.length() < 4 || contrasena.length() > 10) {
            throw new IllegalArgumentException("La contraseña debe tener entre 4 y 10 caracteres.");
        }
    }

    private void validarCorreoManual(String correo) {
        if (correo == null || !correo.matches(ReglasUsuario.CORREO_PERMITIDO)) {
            throw new IllegalArgumentException(ReglasUsuario.MENSAJE_CORREO);
        }
    }

    private String normalizarCorreo(String correo) {
        return correo == null ? null : correo.trim().toLowerCase(Locale.ROOT);
    }

    private String normalizarRut(String rut) {
        // Se guarda tal como lo escribió el usuario para no romper RUN ya registrados
        return rut == null ? null : rut.trim();
    }

    private String recortar(String texto) {
        return texto == null ? null : texto.trim();
    }
}
